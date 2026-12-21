package com.tiago.androidassistant.audio.stt

// Tags de não-fala que o Whisper emite: "[música]", "[BLANK_AUDIO]", "(música)", "(risos)".
private val NON_SPEECH_TAG = Regex("""\[[^\[\]]*]|\([^()]*\)""")

// Notas musicais que o Whisper às vezes devolve em trechos de música/ruído.
private val MUSIC_SYMBOLS = Regex("[♪♫♬♩]")
private val SPACE_BEFORE_PUNCT = Regex("""\s+([.,!?;:…])""")
private val MULTI_SPACE = Regex("""\s{2,}""")

/**
 * Limpa a saída do Whisper: remove tags de não-fala entre colchetes ou parênteses
 * e notas musicais, junta os espaços e faz trim. Devolve "" se não sobrar letra
 * nem dígito (só pontuação ou espaço), para o chamador tratar como "sem fala".
 */
internal fun cleanWhisperText(raw: String): String {
    val text = raw
        .replace(NON_SPEECH_TAG, " ")
        .replace(MUSIC_SYMBOLS, " ")
        .replace(SPACE_BEFORE_PUNCT, "$1")
        .replace(MULTI_SPACE, " ")
        .trim()
    return if (text.any { it.isLetterOrDigit() }) text else ""
}
