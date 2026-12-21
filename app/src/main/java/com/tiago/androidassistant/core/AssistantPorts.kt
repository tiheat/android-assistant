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
    /**
     * Pede o foco; devolve `false` se o sistema recusou (ex.: ligação em curso) e então
     * não se deve tocar áudio. [onLost] é chamado se outro app tomar o foco depois.
     */
    fun acquire(onLost: () -> Unit): Boolean

    fun release()

    object None : AudioFocus {
        override fun acquire(onLost: () -> Unit) = true
        override fun release() = Unit
    }
}

/** Sinais sonoros curtos do loop de voz. */
interface AudioCues {
    /** "Estou ouvindo", logo depois da wake word. */
    fun onWake()

    /** A interação falhou (LLM, configuração, nada ouvido…): o aviso não fica mudo. */
    fun onError()

    object None : AudioCues {
        override fun onWake() = Unit
        override fun onError() = Unit
    }
}

/**
 * Mantém a CPU acordada durante uma interação (tela apagada, microfone fechado).
 * Idempotente: [acquire] repetido não empilha; [release] sem posse não faz nada.
 */
interface CpuWakeLock {
    fun acquire()
    fun release()

    object None : CpuWakeLock {
        override fun acquire() = Unit
        override fun release() = Unit
    }
}
