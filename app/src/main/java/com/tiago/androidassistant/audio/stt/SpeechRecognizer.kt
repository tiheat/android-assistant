package com.tiago.androidassistant.audio.stt

/** Taxa de amostragem esperada por todo o pipeline de STT/VAD. */
const val STT_SAMPLE_RATE: Int = 16_000

/**
 * Reconhecedor de fala offline: recebe um utterance completo e devolve o texto.
 *
 * Não confundir com `android.speech.SpeechRecognizer` (serviço do sistema).
 */
interface SpeechRecognizer : AutoCloseable {
    /**
     * Transcreve [samples] (PCM float mono em [-1, 1], [sampleRate] Hz).
     * Retorna o texto sem espaços nas pontas; string vazia se não houver fala.
     */
    suspend fun transcribe(samples: FloatArray, sampleRate: Int = STT_SAMPLE_RATE): String

    /**
     * Aviso sobre a última [transcribe] que deu certo por um caminho degradado (ex.: o
     * servidor falhou e a transcrição foi a do aparelho); `null` = nada a avisar.
     */
    val notice: String? get() = null
}
