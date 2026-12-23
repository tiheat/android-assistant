package com.tiago.androidassistant.audio.tts

import android.content.Context
import android.media.AudioAttributes
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import java.util.Locale
import java.util.concurrent.Executors
import java.util.concurrent.ScheduledExecutorService
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicLong

/** Callbacks do motor TTS, sem tipos Android (permite testar a recuperação na JVM). */
internal interface TtsProgressCallbacks {
    fun onStart(utteranceId: String?)
    fun onDone(utteranceId: String?)
    fun onError(utteranceId: String?, errorCode: Int)
    fun onStop(utteranceId: String?, interrupted: Boolean)
}

/** Fino sobre o `TextToSpeech` nativo; o fake nos testes JVM implementa esta porta. */
internal interface TtsEngine {
    fun setProgressCallbacks(callbacks: TtsProgressCallbacks)
    fun setLanguage(locale: Locale): Int
    fun speak(text: String, queueMode: Int, utteranceId: String): Int
    fun stop(): Int
    fun shutdown()
}

internal fun interface TtsEngineFactory {
    fun create(onInit: (Int) -> Unit): TtsEngine
}

internal fun interface ScheduledTimeout {
    fun cancel()
}

internal fun interface TimeoutScheduler {
    fun schedule(delayMs: Long, task: () -> Unit): ScheduledTimeout
}

private object DefaultTimeoutScheduler : TimeoutScheduler {
    private val executor: ScheduledExecutorService = Executors.newSingleThreadScheduledExecutor { r ->
        Thread(r, "AndroidTtsWatchdog").apply { isDaemon = true }
    }

    override fun schedule(delayMs: Long, task: () -> Unit): ScheduledTimeout {
        val future = executor.schedule(task, delayMs, TimeUnit.MILLISECONDS)
        return ScheduledTimeout { future.cancel(false) }
    }
}

private class AndroidTtsEngine(private val tts: TextToSpeech) : TtsEngine {
    init {
        // Fala do assistente: o sistema trata como USAGE_ASSISTANT/SPEECH (volume e ducking
        // coerentes com o foco de áudio transitório pedido pelo controlador).
        tts.setAudioAttributes(
            AudioAttributes.Builder()
                .setUsage(AudioAttributes.USAGE_ASSISTANT)
                .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                .build(),
        )
    }

    override fun setProgressCallbacks(callbacks: TtsProgressCallbacks) {
        tts.setOnUtteranceProgressListener(
            object : UtteranceProgressListener() {
                override fun onStart(utteranceId: String?) = callbacks.onStart(utteranceId)

                override fun onDone(utteranceId: String?) = callbacks.onDone(utteranceId)

                @Suppress("OVERRIDE_DEPRECATION")
                override fun onError(utteranceId: String?) = callbacks.onError(utteranceId, TextToSpeech.ERROR)

                override fun onError(utteranceId: String?, errorCode: Int) =
                    callbacks.onError(utteranceId, errorCode)

                override fun onStop(utteranceId: String?, interrupted: Boolean) =
                    callbacks.onStop(utteranceId, interrupted)
            },
        )
    }

    override fun setLanguage(locale: Locale): Int = tts.setLanguage(locale)

    override fun speak(text: String, queueMode: Int, utteranceId: String): Int =
        tts.speak(text, queueMode, null, utteranceId)

    override fun stop(): Int = tts.stop()

    override fun shutdown() {
        tts.shutdown()
    }
}

/**
 * [SpeechSynthesizer] baseado no [TextToSpeech] nativo do Android.
 *
 * - Inicializa de forma assíncrona (`OnInitListener`); textos falados antes da
 *   inicialização concluir ficam num buffer curto e são enfileirados em seguida.
 * - Tenta `pt-BR` e cai para `pt`; se nenhum estiver disponível, emite
 *   [TtsEvent.Error] e ignora falas sem crashar.
 * - Enfileira com [TextToSpeech.QUEUE_ADD] e usa um `utteranceId` único por
 *   trecho; [isSpeaking] e [TtsEvent.Completed] sinalizam o fim da fila.
 * - Cada trecho tem um watchdog proporcional ao tamanho do texto ([TtsTimeouts]).
 *   Se o serviço TTS morrer/atualizar e o `onDone` não chegar, ou o motor reportar
 *   erro, o motor antigo é desligado (`shutdown`) e um novo `TextToSpeech` é criado:
 *   a fila é encerrada com [TtsEvent.Error] + [TtsEvent.Completed] e o microfone do
 *   controlador é liberado no prazo em vez de esperar os 120 s do teto total.
 */
class AndroidTtsSynthesizer internal constructor(
    private val engineFactory: TtsEngineFactory,
    private val scheduler: TimeoutScheduler = DefaultTimeoutScheduler,
) : SpeechSynthesizer {

    constructor(context: Context) : this(
        engineFactory = TtsEngineFactory { onInit ->
            AndroidTtsEngine(
                TextToSpeech(context.applicationContext) { status -> onInit(status) },
            )
        },
    )

    private val instanceId = INSTANCE_IDS.incrementAndGet()
    private val utteranceIds = AtomicLong(0)

    private val lock = Any()

    /** utteranceId -> prazo (ms), na ordem em que foi enfileirado (cabeça primeiro). */
    private val pending = LinkedHashMap<String, Long>()
    private val pendingBeforeInit = ArrayDeque<String>()
    private var activeTimeout: ScheduledTimeout? = null
    private var tts: TtsEngine? = null
    private var pendingInitStatus: Int? = null
    private var generation = 0L
    private var initFinished = false
    private var initFailed = false
    private var languageAvailable = false
    private var released = false

    private val _events = MutableSharedFlow<TtsEvent>(extraBufferCapacity = EVENT_BUFFER)
    override val events: Flow<TtsEvent> = _events.asSharedFlow()

    private val _isReady = MutableStateFlow(false)
    override val isReady: StateFlow<Boolean> = _isReady.asStateFlow()

    private val _isSpeaking = MutableStateFlow(false)
    override val isSpeaking: StateFlow<Boolean> = _isSpeaking.asStateFlow()

    private val progressCallbacks = object : TtsProgressCallbacks {
        override fun onStart(utteranceId: String?) {
            if (utteranceId == null) return
            _events.tryEmit(TtsEvent.UtteranceStarted(utteranceId))
        }

        override fun onDone(utteranceId: String?) {
            if (utteranceId == null) return
            finishUtterance(utteranceId)
        }

        override fun onError(utteranceId: String?, errorCode: Int) {
            failUtterance(utteranceId, errorCode)
        }

        override fun onStop(utteranceId: String?, interrupted: Boolean) {
            if (utteranceId == null) return
            synchronized(lock) { removePendingLocked(utteranceId) }
        }
    }

    init {
        startEngine()
    }

    /** Cria um motor novo (primeira vez ou recriação depois de erro/timeout). */
    private fun startEngine() {
        val gen: Long
        synchronized(lock) {
            if (released) return
            gen = ++generation
            initFinished = false
            initFailed = false
            languageAvailable = false
            pendingInitStatus = null
        }
        val listener: (Int) -> Unit = { status -> handleInitCallback(gen, status) }
        val engine: TtsEngine? = try {
            engineFactory.create(listener)
        } catch (e: Exception) {
            synchronized(lock) {
                if (!released && generation == gen) {
                    initFinished = true
                    initFailed = true
                    pendingBeforeInit.clear()
                    _isReady.value = false
                    _isSpeaking.value = false
                }
            }
            _events.tryEmit(TtsEvent.Error("Falha ao criar o motor TTS", cause = e))
            null
        }

        if (engine != null) {
            var releaseNow = false
            var statusToHandle: Int? = null
            synchronized(lock) {
                if (released || generation != gen) {
                    releaseNow = true
                } else {
                    tts = engine
                    // Caso raro de callback síncrono antes do construtor retornar.
                    statusToHandle = pendingInitStatus
                    pendingInitStatus = null
                }
            }
            if (releaseNow) {
                runCatching { engine.shutdown() }
            } else if (statusToHandle != null) {
                onInit(gen, statusToHandle)
            }
        }
    }

    private fun handleInitCallback(gen: Long, status: Int) {
        var runNow = true
        synchronized(lock) {
            if (released || gen != generation) return
            if (tts == null) {
                pendingInitStatus = status
                runNow = false
            }
        }
        if (runNow) onInit(gen, status)
    }

    private fun onInit(gen: Long, status: Int) {
        val buffered: List<String>
        synchronized(lock) {
            if (released || gen != generation || initFinished) return
            initFinished = true
            if (status != TextToSpeech.SUCCESS) {
                initFailed = true
                languageAvailable = false
                pendingBeforeInit.clear()
                _isReady.value = false
                _isSpeaking.value = false
                _events.tryEmit(TtsEvent.Error("Falha ao inicializar o TTS (status=$status)"))
                return
            }
            val engine = tts
            if (engine == null) {
                initFailed = true
                pendingBeforeInit.clear()
                _isReady.value = false
                _isSpeaking.value = false
                _events.tryEmit(TtsEvent.Error("Motor TTS indisponível"))
                return
            }
            languageAvailable = selectLanguage(engine)
            if (!languageAvailable) {
                pendingBeforeInit.clear()
                _isReady.value = false
                _isSpeaking.value = false
                _events.tryEmit(TtsEvent.Error("Idioma pt-BR/pt indisponível no TTS"))
                return
            }
            val configured = runCatching { engine.setProgressCallbacks(progressCallbacks) }.isSuccess
            if (!configured) {
                initFailed = true
                languageAvailable = false
                pendingBeforeInit.clear()
                _isReady.value = false
                _isSpeaking.value = false
                _events.tryEmit(TtsEvent.Error("Falha ao configurar o TTS"))
                return
            }
            _isReady.value = true
            buffered = pendingBeforeInit.toList()
            pendingBeforeInit.clear()
            _isSpeaking.value = pending.isNotEmpty() || buffered.isNotEmpty()
        }
        buffered.forEach { speakNow(it) }
    }

    private fun selectLanguage(engine: TtsEngine): Boolean {
        val ptBr = runCatching { engine.setLanguage(Locale("pt", "BR")).isLanguageSupported() }
            .getOrDefault(false)
        if (ptBr) return true
        return runCatching { engine.setLanguage(Locale("pt")).isLanguageSupported() }
            .getOrDefault(false)
    }

    private fun Int.isLanguageSupported(): Boolean =
        this != TextToSpeech.LANG_MISSING_DATA && this != TextToSpeech.LANG_NOT_SUPPORTED

    override fun speak(text: String) {
        // Última defesa: mesmo um chamador direto nunca enfileira markdown/emojis/URLs.
        val speakable = SpeechTextSanitizer.sanitize(text)
        if (speakable.isEmpty()) return

        var bufferFull = false
        var notReady = false
        var toSpeak: String? = null
        synchronized(lock) {
            if (released) return
            if (!initFinished) {
                if (pendingBeforeInit.size >= MAX_PENDING_BEFORE_INIT) {
                    bufferFull = true
                } else {
                    pendingBeforeInit.addLast(speakable)
                    _isSpeaking.value = true
                }
            } else if (initFailed || !languageAvailable) {
                notReady = true
            } else {
                toSpeak = speakable
            }
        }

        if (bufferFull) {
            _events.tryEmit(TtsEvent.Error("Buffer de falas antes da inicialização do TTS cheio"))
            return
        }
        if (notReady) {
            _events.tryEmit(TtsEvent.Error("TTS indisponível"))
            return
        }
        if (toSpeak != null) speakNow(toSpeak)
    }

    private fun speakNow(text: String) {
        val utteranceId = "tts-$instanceId-${utteranceIds.incrementAndGet()}"
        val engine: TtsEngine
        synchronized(lock) {
            if (released || !initFinished || initFailed || !languageAvailable) return
            engine = tts ?: return
            pending[utteranceId] = TtsTimeouts.utteranceTimeoutMs(text)
            armHeadTimeoutLocked()
            _isSpeaking.value = true
        }

        val result = try {
            engine.speak(text, TextToSpeech.QUEUE_ADD, utteranceId)
        } catch (e: Exception) {
            if (synchronized(lock) { pending.containsKey(utteranceId) }) {
                recoverEngine(utteranceId, "Falha ao enfileirar fala no TTS", e)
            }
            return
        }
        if (result == TextToSpeech.ERROR && synchronized(lock) { pending.containsKey(utteranceId) }) {
            recoverEngine(utteranceId, "Falha ao enfileirar fala no TTS")
        }
    }

    /** Arma o watchdog só para a cabeça da fila (o TTS fala em sequência). */
    private fun armHeadTimeoutLocked() {
        activeTimeout?.cancel()
        activeTimeout = null
        if (released || pending.isEmpty()) return
        val head = pending.entries.first()
        val expectedGeneration = generation
        activeTimeout = scheduler.schedule(head.value) {
            onUtteranceTimeout(expectedGeneration, head.key)
        }
    }

    private fun onUtteranceTimeout(expectedGeneration: Long, utteranceId: String) {
        val shouldRecover = synchronized(lock) {
            if (released || generation != expectedGeneration) return
            pending.containsKey(utteranceId)
        }
        if (shouldRecover) {
            recoverEngine(utteranceId, "Tempo esgotado ao falar trecho no TTS")
        }
    }

    private fun finishUtterance(utteranceId: String) {
        val removed = synchronized(lock) { removePendingLocked(utteranceId) }
        if (!removed) return
        val empty = synchronized(lock) {
            updateSpeakingLocked()
            pending.isEmpty()
        }
        _events.tryEmit(TtsEvent.UtteranceCompleted(utteranceId))
        if (empty) _events.tryEmit(TtsEvent.Completed)
    }

    private fun failUtterance(utteranceId: String?, errorCode: Int) {
        if (utteranceId == null) {
            recoverEngine(null, "Erro no TTS (código $errorCode)")
            return
        }
        val wasPending = synchronized(lock) { pending.containsKey(utteranceId) }
        if (!wasPending) return
        recoverEngine(utteranceId, "Erro ao falar trecho (código $errorCode)")
    }

    /**
     * Motor morto/erro/timeout: descarta a fila no motor antigo (ela não vai terminar),
     * desliga o `TextToSpeech` e recria outro. O próximo `speak` já usa o motor novo
     * (e textos falados durante a reinicialização ficam no buffer curto).
     */
    private fun recoverEngine(utteranceId: String?, message: String, cause: Throwable? = null) {
        val dead: TtsEngine?
        val hadPending: Boolean
        synchronized(lock) {
            if (released) return
            activeTimeout?.cancel()
            activeTimeout = null
            hadPending = pending.isNotEmpty()
            pending.clear()
            _isReady.value = false
            initFinished = false
            initFailed = false
            languageAvailable = false
            generation++ // callbacks atrasados do motor antigo são ignorados
            dead = tts
            tts = null
            _isSpeaking.value = pendingBeforeInit.isNotEmpty()
        }
        _events.tryEmit(TtsEvent.Error(message, utteranceId, cause))
        if (hadPending) _events.tryEmit(TtsEvent.Completed)
        if (dead != null) {
            runCatching { dead.stop() }
            runCatching { dead.shutdown() }
        }
        startEngine()
    }

    /** Deve ser chamado com [lock] adquirido. */
    private fun removePendingLocked(utteranceId: String): Boolean {
        val removed = pending.remove(utteranceId) != null
        if (removed) {
            armHeadTimeoutLocked()
            updateSpeakingLocked()
        }
        return removed
    }

    /** Deve ser chamado com [lock] adquirido. */
    private fun updateSpeakingLocked() {
        _isSpeaking.value = pending.isNotEmpty() || pendingBeforeInit.isNotEmpty()
    }

    override fun stop() {
        val engine: TtsEngine?
        synchronized(lock) {
            activeTimeout?.cancel()
            activeTimeout = null
            pendingBeforeInit.clear()
            pending.clear()
            _isSpeaking.value = false
            engine = tts
        }
        try {
            engine?.stop()
        } catch (_: Exception) {
            // stop() é best-effort; nunca deve derrubar quem interrompe a fala.
        }
    }

    override fun release() {
        val engine: TtsEngine?
        synchronized(lock) {
            if (released) return
            released = true
            activeTimeout?.cancel()
            activeTimeout = null
            generation++
            pendingBeforeInit.clear()
            pending.clear()
            initFailed = false
            languageAvailable = false
            _isSpeaking.value = false
            _isReady.value = false
            engine = tts
            tts = null
        }
        if (engine != null) {
            try {
                engine.stop()
            } catch (_: Exception) {
            }
            try {
                engine.shutdown()
            } catch (_: Exception) {
            }
        }
    }

    private companion object {
        const val EVENT_BUFFER = 64
        const val MAX_PENDING_BEFORE_INIT = 64
        val INSTANCE_IDS = AtomicLong(0)
    }
}
