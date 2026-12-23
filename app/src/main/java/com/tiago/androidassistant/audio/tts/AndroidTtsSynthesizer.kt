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
import java.util.concurrent.ScheduledThreadPoolExecutor
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicLong

/** Callbacks do motor TTS, sem tipos Android (permite testar a recuperação na JVM). */
internal interface TtsProgressCallbacks {
    fun onStart(utteranceId: String?)
    fun onDone(utteranceId: String?)
    fun onError(utteranceId: String?, errorCode: Int)
    fun onStop(utteranceId: String?, interrupted: Boolean)
    fun onRangeStart(utteranceId: String?, start: Int, end: Int, frame: Int)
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

internal interface TimeoutScheduler {
    fun schedule(delayMs: Long, task: () -> Unit): ScheduledTimeout
    fun shutdown() {}
}

/** Executor próprio de cada sintetizador; cancela tarefas removidas para não prender a fila. */
private class DefaultTimeoutScheduler : TimeoutScheduler {
    private val executor = ScheduledThreadPoolExecutor(1) { r ->
        Thread(r, "AndroidTtsWatchdog").apply { isDaemon = true }
    }.apply {
        removeOnCancelPolicy = true
        executeExistingDelayedTasksAfterShutdownPolicy = false
    }

    override fun schedule(delayMs: Long, task: () -> Unit): ScheduledTimeout {
        val future = executor.schedule(task, delayMs, TimeUnit.MILLISECONDS)
        return ScheduledTimeout { future.cancel(false) }
    }

    override fun shutdown() {
        executor.shutdownNow()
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

                override fun onRangeStart(utteranceId: String?, start: Int, end: Int, frame: Int) =
                    callbacks.onRangeStart(utteranceId, start, end, frame)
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
 *   [TtsEvent.Error]. Em falha de init o motor é desligado e a próxima fala tenta
 *   inicializar de novo (sem travar para sempre em `initFailed`).
 * - Enfileira com [TextToSpeech.QUEUE_ADD] e usa um `utteranceId` único por
 *   trecho; [isSpeaking] e [TtsEvent.Completed] sinalizam o fim da fila.
 * - Frases longas são divididas em trechos ([TtsTimeoutPolicy.splitForSpeech]);
 *   cada trecho tem um watchdog proporcional ao tamanho ([TtsTimeoutPolicy]).
 *   O watchdog é armado só para a cabeça da fila e não é reiniciado ao
 *   adicionar/remover frases que não são a cabeça; `onRangeStart` renova o prazo
 *   de um TTS lento que está progredindo. Em erro/timeout (ou `speak` que falha)
 *   o motor antigo é desligado (`shutdown`) e um novo `TextToSpeech` é criado.
 */
class AndroidTtsSynthesizer internal constructor(
    private val engineFactory: TtsEngineFactory,
    private val scheduler: TimeoutScheduler = DefaultTimeoutScheduler(),
    private val timeoutPolicy: TtsTimeoutPolicy = TtsTimeouts.Default,
    private val clockMs: () -> Long = { System.nanoTime() / 1_000_000L },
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
    private var armedHeadId: String? = null
    private var armedHeadDeadlineMs: Long? = null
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

    init {
        startEngine()
    }

    /**
     * Callbacks ligados a uma geração do motor: callbacks atrasados do motor antigo
     * (inclusive `onError(null)`) são ignorados depois de shutdown/recriação.
     */
    private fun callbacksFor(expectedGeneration: Long): TtsProgressCallbacks = object : TtsProgressCallbacks {
        private fun current(): Boolean = synchronized(lock) { !released && generation == expectedGeneration }

        override fun onStart(utteranceId: String?) {
            if (utteranceId != null && current()) _events.tryEmit(TtsEvent.UtteranceStarted(utteranceId))
        }

        override fun onDone(utteranceId: String?) {
            if (utteranceId != null && current()) finishUtterance(utteranceId)
        }

        override fun onError(utteranceId: String?, errorCode: Int) {
            if (current()) failUtterance(utteranceId, errorCode)
        }

        override fun onStop(utteranceId: String?, interrupted: Boolean) {
            if (utteranceId != null && current()) {
                synchronized(lock) { removePendingLocked(utteranceId) }
            }
        }

        override fun onRangeStart(utteranceId: String?, start: Int, end: Int, frame: Int) {
            if (utteranceId != null && current()) renewHeadTimeout(utteranceId)
        }
    }

    /** Cria um motor novo (primeira vez, recriação depois de erro/timeout ou retry de init). */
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
            var dead: TtsEngine? = null
            var hadBuffered = false
            synchronized(lock) {
                if (!released && generation == gen) {
                    initFinished = true
                    initFailed = true
                    hadBuffered = pendingBeforeInit.isNotEmpty()
                    pendingBeforeInit.clear()
                    _isReady.value = false
                    _isSpeaking.value = false
                    dead = tts
                    tts = null
                    generation++
                }
            }
            if (dead != null) runCatching { dead.shutdown() }
            _events.tryEmit(TtsEvent.Error("Falha ao criar o motor TTS", cause = e))
            if (hadBuffered) _events.tryEmit(TtsEvent.Completed)
            return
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
        val buffered = mutableListOf<String>()
        var failure: String? = null
        var dead: TtsEngine? = null
        var hadBuffered = false
        synchronized(lock) {
            if (released || gen != generation || initFinished) return
            initFinished = true
            val engine = tts
            when {
                status != TextToSpeech.SUCCESS -> {
                    failure = "Falha ao inicializar o TTS (status=$status)"
                    dead = engine
                    tts = null
                }
                engine == null -> failure = "Motor TTS indisponível"
                !selectLanguage(engine) -> {
                    failure = "Idioma pt-BR/pt indisponível no TTS"
                    dead = engine
                    tts = null
                }
                runCatching { engine.setProgressCallbacks(callbacksFor(gen)) }.isFailure -> {
                    failure = "Falha ao configurar o TTS"
                    dead = engine
                    tts = null
                }
                else -> {
                    languageAvailable = true
                    _isReady.value = true
                    buffered.addAll(pendingBeforeInit)
                    pendingBeforeInit.clear()
                    _isSpeaking.value = pending.isNotEmpty() || buffered.isNotEmpty()
                }
            }
            if (failure != null) {
                initFailed = true
                languageAvailable = false
                hadBuffered = pendingBeforeInit.isNotEmpty()
                pendingBeforeInit.clear()
                _isReady.value = false
                _isSpeaking.value = false
                generation++ // callbacks atrasados do motor que falhou não valem mais
                _events.tryEmit(TtsEvent.Error(failure!!))
                if (hadBuffered) _events.tryEmit(TtsEvent.Completed)
            }
        }
        if (dead != null) runCatching { dead.shutdown() }
        if (failure == null) buffered.forEach { speakNow(it) }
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
        val chunks = timeoutPolicy.splitForSpeech(speakable)
        if (chunks.isEmpty()) return

        var bufferFull = false
        var notReady = false
        var retryInit = false
        var toSpeak: List<String> = emptyList()
        synchronized(lock) {
            if (released) return
            when {
                initFailed && initFinished -> {
                    if (pendingBeforeInit.size + chunks.size > MAX_PENDING_BEFORE_INIT) {
                        bufferFull = true
                    } else {
                        chunks.forEach(pendingBeforeInit::addLast)
                        _isSpeaking.value = true
                        retryInit = true
                    }
                }
                !initFinished -> {
                    if (pendingBeforeInit.size + chunks.size > MAX_PENDING_BEFORE_INIT) {
                        bufferFull = true
                    } else {
                        chunks.forEach(pendingBeforeInit::addLast)
                        _isSpeaking.value = true
                    }
                }
                !languageAvailable -> notReady = true
                else -> toSpeak = chunks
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
        if (retryInit) startEngine()
        toSpeak.forEach { speakNow(it) }
    }

    private fun speakNow(text: String) {
        val utteranceId = "tts-$instanceId-${utteranceIds.incrementAndGet()}"
        val engine: TtsEngine
        synchronized(lock) {
            if (released || !initFinished || initFailed || !languageAvailable) return
            engine = tts ?: return
            pending[utteranceId] = timeoutPolicy.utteranceTimeoutMs(text)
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

    /**
     * Arma o watchdog só para a cabeça da fila. Se a cabeça continua a mesma (frase nova
     * adicionada atrás ou remoção de não-cabeça), mantém o prazo original sem reiniciar.
     */
    private fun armHeadTimeoutLocked() {
        val headId = pending.keys.firstOrNull()
        if (headId == null) {
            cancelArmedTimeoutLocked()
            return
        }
        if (headId == armedHeadId && activeTimeout != null) return
        cancelArmedTimeoutLocked()
        val timeoutMs = pending.getValue(headId)
        val expectedGeneration = generation
        armedHeadId = headId
        armedHeadDeadlineMs = clockMs() + timeoutMs
        activeTimeout = scheduler.schedule(timeoutMs) {
            onUtteranceTimeout(expectedGeneration, headId)
        }
    }

    /** `onRangeStart` do motor: o trecho está progredindo, então renova o prazo da cabeça. */
    private fun renewHeadTimeout(utteranceId: String) {
        synchronized(lock) {
            if (released || armedHeadId != utteranceId || armedHeadDeadlineMs == null) return
            val timeoutMs = pending[utteranceId] ?: return
            activeTimeout?.cancel()
            val expectedGeneration = generation
            armedHeadDeadlineMs = clockMs() + timeoutMs
            activeTimeout = scheduler.schedule(timeoutMs) {
                onUtteranceTimeout(expectedGeneration, utteranceId)
            }
        }
    }

    /** Deve ser chamado com [lock] adquirido. */
    private fun cancelArmedTimeoutLocked() {
        activeTimeout?.cancel()
        activeTimeout = null
        armedHeadId = null
        armedHeadDeadlineMs = null
    }

    private fun onUtteranceTimeout(expectedGeneration: Long, utteranceId: String) {
        val shouldRecover = synchronized(lock) {
            if (released || generation != expectedGeneration) return
            armedHeadId == utteranceId && pending.containsKey(utteranceId)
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
            cancelArmedTimeoutLocked()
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
            cancelArmedTimeoutLocked()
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
            cancelArmedTimeoutLocked()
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
        scheduler.shutdown()
    }

    private companion object {
        const val EVENT_BUFFER = 64
        const val MAX_PENDING_BEFORE_INIT = 64
        val INSTANCE_IDS = AtomicLong(0)
    }
}
