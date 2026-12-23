package com.tiago.androidassistant.audio.tts

/**
 * Tetos de tempo da fala (P2-6).
 *
 * O `replyTimeoutMs` (120 s) continua sendo o teto total de Thinking + Speaking; além dele,
 * cada trecho falado tem um teto próprio proporcional ao tamanho do texto. Frases longas são
 * divididas em trechos menores ([splitForSpeech]) e o watchdog é renovado a cada `onRangeStart`
 * do motor, para não matar um TTS lento que está progredindo.
 */
data class TtsTimeoutPolicy(
    val minUtteranceTimeoutMs: Long = 15_000L,
    val maxUtteranceTimeoutMs: Long = 60_000L,
    val baseUtteranceTimeoutMs: Long = 12_000L,
    val perCharTimeoutMs: Long = 50L,
    val maxUtteranceChars: Int = 240,
) {
    init {
        require(maxUtteranceChars > 0) { "maxUtteranceChars deve ser > 0" }
        require(minUtteranceTimeoutMs > 0 && maxUtteranceTimeoutMs >= minUtteranceTimeoutMs)
    }

    /** Teto (ms) para um trecho com [text] caracteres já sanitizado. */
    fun utteranceTimeoutMs(text: String): Long {
        val raw = baseUtteranceTimeoutMs + text.length.toLong() * perCharTimeoutMs
        return raw.coerceIn(minUtteranceTimeoutMs, maxUtteranceTimeoutMs)
    }

    /**
     * Divide um texto longo em trechos de até [maxUtteranceChars], preferindo pontuação/espaço
     * para não cortar palavras no meio. Mantém o texto original concatenado (sem duplicar).
     */
    fun splitForSpeech(text: String): List<String> {
        if (text.length <= maxUtteranceChars) return if (text.isEmpty()) emptyList() else listOf(text)
        val chunks = mutableListOf<String>()
        var start = 0
        while (start < text.length) {
            while (start < text.length && text[start].isWhitespace()) start++
            if (start >= text.length) break
            val hardEnd = minOf(start + maxUtteranceChars, text.length)
            if (hardEnd == text.length) {
                text.substring(start).trim().takeIf { it.isNotEmpty() }?.let(chunks::add)
                break
            }
            var end = hardEnd
            val minEnd = start + maxUtteranceChars / 2
            for (i in hardEnd downTo minEnd) {
                val c = text[i - 1]
                if (c.isWhitespace() || c in ".!?;:,") {
                    end = i
                    break
                }
            }
            val piece = text.substring(start, end).trim()
            if (piece.isNotEmpty()) chunks += piece
            start = if (end > start) end else hardEnd
        }
        return chunks
    }
}

object TtsTimeouts {
    /** Piso para uma frase curta (15 s). */
    const val MIN_UTTERANCE_TIMEOUT_MS = 15_000L

    /** Teto para um trecho (60 s; o padrão também é parametrizável via [TtsTimeoutPolicy]). */
    const val MAX_UTTERANCE_TIMEOUT_MS = 60_000L

    /** Tempo base de uma frase + acréscimo por caractere (~20 car/s). */
    const val BASE_UTTERANCE_TIMEOUT_MS = 12_000L
    const val PER_CHAR_TIMEOUT_MS = 50L

    /** Tamanho máximo de um trecho enviado ao TTS (evita frase gigante sem progresso). */
    const val MAX_UTTERANCE_CHARS = 240

    /** Aviso quando a fila do TTS não esvazia dentro do orçamento dos trechos. */
    const val SPEECH_DRAIN_TIMEOUT_MESSAGE = "Tempo esgotado na fala"

    val Default = TtsTimeoutPolicy(
        minUtteranceTimeoutMs = MIN_UTTERANCE_TIMEOUT_MS,
        maxUtteranceTimeoutMs = MAX_UTTERANCE_TIMEOUT_MS,
        baseUtteranceTimeoutMs = BASE_UTTERANCE_TIMEOUT_MS,
        perCharTimeoutMs = PER_CHAR_TIMEOUT_MS,
        maxUtteranceChars = MAX_UTTERANCE_CHARS,
    )

    /** Teto (ms) para um trecho com [text] caracteres já sanitizado. */
    fun utteranceTimeoutMs(text: String): Long = Default.utteranceTimeoutMs(text)

    /** Divide [text] em trechos faláveis com tamanho limitado. */
    fun splitForSpeech(text: String): List<String> = Default.splitForSpeech(text)
}
