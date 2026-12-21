package com.tiago.androidassistant.core

import com.tiago.androidassistant.audio.stt.SpeechRecognizer
import com.tiago.androidassistant.audio.vad.VoiceActivityDetector
import com.tiago.androidassistant.audio.wake.WakeWordDetector
import kotlinx.coroutines.flow.Flow

/**
 * Microfone do assistente (um único `AudioRecord` em produção, fake nos testes).
 * O mesmo microfone alimenta o KWS no [AssistantState.Listening] e o VAD no
 * [AssistantState.Capturing], sem reabrir entre os dois.
 */
interface Microphone {
    /** Falhas de leitura depois de aberto (mensagem legível). */
    val failures: Flow<String>

    /**
     * Abre o microfone e entrega cada bloco (PCM float mono 16 kHz) em [onSamples],
     * na thread de captura (não bloqueie). Lança [MicrophoneException] se não abrir.
     */
    fun start(onSamples: (FloatArray) -> Unit)

    /** Fecha o microfone; ao voltar, [onSamples] não é mais chamado. Idempotente. */
    fun stop()
}

class MicrophoneException(message: String) : Exception(message)

/** Motores nativos de uma sessão: wake word, VAD e STT. */
class VoiceEngines(
    val wake: WakeWordDetector,
    val vad: VoiceActivityDetector,
    val recognizer: SpeechRecognizer,
) : AutoCloseable {
    override fun close() {
        runCatching { wake.close() }
        runCatching { vad.close() }
        runCatching { recognizer.close() }
    }
}

/** Garante os modelos no disco (baixando o que faltar) e cria os [VoiceEngines]. */
fun interface VoiceEngineLoader {
    /** [onProgress]: fração do download em 0..1, ou `null` enquanto carrega. */
    suspend fun load(onProgress: (Float?) -> Unit): VoiceEngines
}

/** Foco de áudio durante a interação (abaixa música/vídeo de outros apps). */
interface AudioFocus {
    /** Pede o foco; [onLost] é chamado se outro app (ex.: ligação) tomar o foco. */
    fun acquire(onLost: () -> Unit)

    fun release()

    object None : AudioFocus {
        override fun acquire(onLost: () -> Unit) = Unit
        override fun release() = Unit
    }
}

/** Sinal curto de "estou ouvindo" logo depois da wake word. */
fun interface WakeCue {
    fun play()

    companion object {
        val None = WakeCue { }
    }
}
