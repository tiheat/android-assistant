package com.tiago.androidassistant.audio.tts

/**
 * Tetos de tempo da fala (P2-6).
 *
 * O `replyTimeoutMs` (120 s) continua sendo o teto total de Thinking + Speaking; além dele,
 * cada trecho falado tem um teto próprio proporcional ao tamanho do texto (15 s para frases
 * curtas, até 30 s para frases longas). Se o serviço TTS morrer/atualizar e o `onDone` não
 * chegar, a fala é encerrada no prazo do trecho em vez de segurar o microfone até 120 s.
 */
object TtsTimeouts {
    /** Piso para uma frase curta (15 s). */
    const val MIN_UTTERANCE_TIMEOUT_MS = 15_000L

    /** Teto para uma frase longa (30 s). */
    const val MAX_UTTERANCE_TIMEOUT_MS = 30_000L

    /** Tempo base de uma frase + acréscimo por caractere (~20 car/s). */
    const val BASE_UTTERANCE_TIMEOUT_MS = 12_000L
    const val PER_CHAR_TIMEOUT_MS = 50L

    /** Aviso quando a fila do TTS não esvazia dentro do orçamento dos trechos. */
    const val SPEECH_DRAIN_TIMEOUT_MESSAGE = "Tempo esgotado na fala"

    /** Teto (ms) para um trecho com [text] caracteres já sanitizado. */
    fun utteranceTimeoutMs(text: String): Long {
        val raw = BASE_UTTERANCE_TIMEOUT_MS + text.length.toLong() * PER_CHAR_TIMEOUT_MS
        return raw.coerceIn(MIN_UTTERANCE_TIMEOUT_MS, MAX_UTTERANCE_TIMEOUT_MS)
    }
}
