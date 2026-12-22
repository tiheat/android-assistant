package com.tiago.androidassistant.audio.tts

import android.content.Context
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import java.util.Locale
import java.util.concurrent.atomic.AtomicLong

/**
 * [SpeechSynthesizer] baseado no [TextToSpeech] nativo do Android.
 *
 * - Inicializa de forma assíncrona (`OnInitListener`); textos falados antes da
 *   inicialização concluir ficam num buffer curto e são enfileirados em seguida.
 * - Tenta `pt-BR` e cai para `pt`; se nenhum estiver disponível, emite
 *   [TtsEvent.Error] e ignora falas sem crashar.
 * - Enfileira com [TextToSpeech.QUEUE_ADD] e usa um `utteranceId` único por
 *   trecho; [isSpeaking] e [TtsEvent.Completed] sinalizam o fim da fila.
 */
class AndroidTtsSynthesizer(context: Context) : SpeechSynthesizer {

    private val appContext = context.applicationContext
    private val instanceId = INSTANCE_IDS.incrementAndGet()
    private val utteranceIds = AtomicLong(0)

    private val lock = Any()
    private val pendingIds = mutableSetOf<String>()
    private val pendingBeforeInit = ArrayDeque<String>()
    private var tts: TextToSpeech? = null
    private var pendingInitStatus: Int? = null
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

    private val progressListener = object : UtteranceProgressListener() {
        override fun onStart(utteranceId: String?) {
            if (utteranceId == null) return
            _events.tryEmit(TtsEvent.UtteranceStarted(utteranceId))
        }

        override fun onDone(utteranceId: String?) {
            if (utteranceId == null) return
            finishUtterance(utteranceId)
        }

        @Suppress("OVERRIDE_DEPRECATION")
        override fun onError(utteranceId: String?) {
            failUtterance(utteranceId, TextToSpeech.ERROR)
        }

        override fun onError(utteranceId: String?, errorCode: Int) {
            failUtterance(utteranceId, errorCode)
        }

        override fun onStop(utteranceId: String?, interrupted: Boolean) {
            if (utteranceId == null) return
            val removed = synchronized(lock) { pendingIds.remove(utteranceId) }
            if (removed) updateSpeakingLocked()
        }
    }

    init {
        val engine: TextToSpeech? = try {
            TextToSpeech(appContext) { status -> handleInitCallback(status) }
        } catch (e: Exception) {
            synchronized(lock) {
                initFinished = true
                initFailed = true
                _isSpeaking.value = false
            }
            _events.tryEmit(TtsEvent.Error("Falha ao criar o motor TTS", cause = e))
            null
        }

        if (engine != null) {
            var releaseNow = false
            var statusToHandle: Int? = null
            synchronized(lock) {
                if (released) {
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
                onInit(statusToHandle)
            }
        }
    }

    private fun handleInitCallback(status: Int) {
        var runNow = true
        synchronized(lock) {
            if (!released && tts == null) {
                pendingInitStatus = status
                runNow = false
            }
        }
        if (runNow) onInit(status)
    }

    private fun onInit(status: Int) {
        val buffered: List<String>
        synchronized(lock) {
            if (released || initFinished) return
            initFinished = true
            if (status != TextToSpeech.SUCCESS) {
                initFailed = true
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
            engine.setOnUtteranceProgressListener(progressListener)
            _isReady.value = true
            buffered = pendingBeforeInit.toList()
            pendingBeforeInit.clear()
            _isSpeaking.value = pendingIds.isNotEmpty() || buffered.isNotEmpty()
        }
        buffered.forEach { speakNow(it) }
    }

    private fun selectLanguage(engine: TextToSpeech): Boolean {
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
        val engine: TextToSpeech
        synchronized(lock) {
            if (released || initFailed || !languageAvailable) return
            engine = tts ?: return
            pendingIds.add(utteranceId)
            _isSpeaking.value = true
        }

        val result = try {
            engine.speak(text, TextToSpeech.QUEUE_ADD, null, utteranceId)
        } catch (e: Exception) {
            _events.tryEmit(TtsEvent.Error("Falha ao enfileirar fala no TTS", utteranceId, e))
            TextToSpeech.ERROR
        }
        if (result == TextToSpeech.ERROR) {
            val removed = synchronized(lock) { pendingIds.remove(utteranceId) }
            if (removed) {
                val empty = synchronized(lock) {
                    updateSpeakingLocked()
                    pendingIds.isEmpty()
                }
                _events.tryEmit(TtsEvent.Error("Falha ao enfileirar fala no TTS", utteranceId))
                if (empty) _events.tryEmit(TtsEvent.Completed)
            }
        }
    }

    private fun finishUtterance(utteranceId: String) {
        val removed = synchronized(lock) { pendingIds.remove(utteranceId) }
        if (!removed) return
        val empty = synchronized(lock) {
            updateSpeakingLocked()
            pendingIds.isEmpty()
        }
        _events.tryEmit(TtsEvent.UtteranceCompleted(utteranceId))
        if (empty) _events.tryEmit(TtsEvent.Completed)
    }

    private fun failUtterance(utteranceId: String?, errorCode: Int) {
        if (utteranceId == null) {
            _events.tryEmit(TtsEvent.Error("Erro no TTS (código $errorCode)"))
            return
        }
        val removed = synchronized(lock) { pendingIds.remove(utteranceId) }
        if (!removed) return
        val empty = synchronized(lock) {
            updateSpeakingLocked()
            pendingIds.isEmpty()
        }
        _events.tryEmit(TtsEvent.Error("Erro ao falar trecho (código $errorCode)", utteranceId))
        if (empty) _events.tryEmit(TtsEvent.Completed)
    }

    /** Deve ser chamado com [lock] adquirido. */
    private fun updateSpeakingLocked() {
        _isSpeaking.value = pendingIds.isNotEmpty() || pendingBeforeInit.isNotEmpty()
    }

    override fun stop() {
        val engine: TextToSpeech?
        synchronized(lock) {
            pendingBeforeInit.clear()
            pendingIds.clear()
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
        val engine: TextToSpeech?
        synchronized(lock) {
            if (released) return
            released = true
            pendingBeforeInit.clear()
            pendingIds.clear()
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
