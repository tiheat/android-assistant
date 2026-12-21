package com.tiago.androidassistant.audio.tts

import java.util.Locale

/**
 * Agrupa deltas de texto do streaming do LLM em frases completas para a
 * síntese frase a frase.
 *
 * Regras de quebra:
 * - `.`, `!`, `?` e `…` fecham a frase quando seguidos de espaço, fim do
 *   buffer ou pontuação de fechamento (`"`, `'`, `)`, `”`, `’`, `»`);
 * - `...` (três ou mais pontos) é tratado como reticências;
 * - quebra de linha (`\n`/`\r\n`) sempre fecha a frase;
 * - não quebra decimais (`3.14`), abreviações comuns (`sr.`, `sra.`, `dr.`,
 *   `dra.`, `etc.`...) nem iniciais (`J.`, `K.`).
 *
 * Cada frase devolvida vem com `trim()`; vazias/só espaços são descartadas.
 * [flush] devolve o resto acumulado sem pontuação final.
 */
class SentenceChunker {
    private val buffer = StringBuilder()

    /** Adiciona [delta] e devolve as frases que fecharam neste passo. */
    fun append(delta: String): List<String> {
        if (delta.isEmpty()) return emptyList()
        buffer.append(delta)

        val sentences = mutableListOf<String>()
        while (true) {
            val end = findSentenceEnd() ?: break
            val raw = buffer.substring(0, end)
            buffer.delete(0, end)
            val sentence = raw.trim()
            if (sentence.isNotEmpty()) sentences.add(sentence)
        }
        return sentences
    }

    /** Devolve o restante acumulado (com `trim()`) e limpa o buffer. */
    fun flush(): String? {
        val rest = buffer.toString().trim()
        buffer.setLength(0)
        return rest.ifEmpty { null }
    }

    /** Índice exclusivo do fim da primeira frase fechada, ou null se ainda não há. */
    private fun findSentenceEnd(): Int? {
        val text = buffer
        val length = text.length
        var i = 0
        while (i < length) {
            when (val c = text[i]) {
                '\n', '\r' -> {
                    var end = i + 1
                    if (c == '\r' && end < length && text[end] == '\n') end++
                    return end
                }

                '…' -> {
                    val end = boundaryEnd(text, i + 1)
                    if (end != null) return end
                }

                '.' -> {
                    var j = i
                    while (j < length && text[j] == '.') j++
                    val runLength = j - i
                    if (runLength >= 2) {
                        // Reticências ASCII "..." (ou mais pontos).
                        if (j == length) return j
                        val end = boundaryEnd(text, j)
                        if (end != null) return end
                        i = j
                        continue
                    }

                    val afterDot = i + 1
                    if (afterDot == length) {
                        // Ponto no fim do buffer: segura se ainda pode ser decimal.
                        if (isPendingDecimal(text, i) || isAbbreviationOrInitial(text, i)) {
                            i++
                            continue
                        }
                        return afterDot
                    }

                    if (i > 0 && text[i - 1].isDigit() && text[afterDot].isDigit()) {
                        // Decimal: 3.14
                        i++
                        continue
                    }
                    if (isAbbreviationOrInitial(text, i)) {
                        i++
                        continue
                    }
                    val end = boundaryEnd(text, afterDot)
                    if (end != null) return end
                }

                '!', '?' -> {
                    val end = boundaryEnd(text, i + 1)
                    if (end != null) return end
                }
            }
            i++
        }
        return null
    }

    /**
     * Fim exclusivo da frase a partir do caractere logo após a pontuação,
     * incluindo aspas/parênteses de fechamento. Null se a pontuação ainda não
     * fecha a frase (ex.: seguida de letra ou no meio de um token).
     */
    private fun boundaryEnd(text: CharSequence, afterPunct: Int): Int? {
        var j = afterPunct
        while (j < text.length && text[j] in CLOSING_CHARS) j++
        return when {
            j >= text.length -> j
            text[j].isWhitespace() -> j
            else -> null
        }
    }

    /**
     * `true` quando o ponto está no fim do buffer logo após um número que
     * ainda pode ganhar casas decimais no próximo delta (`3.` + `14`).
     * Se o número já tem um ponto (`3.14.`), o ponto atual fecha a frase.
     */
    private fun isPendingDecimal(text: CharSequence, dotIndex: Int): Boolean {
        if (dotIndex == 0) return false
        if (!text[dotIndex - 1].isDigit()) return false
        var k = dotIndex - 1
        while (k >= 0 && (text[k].isDigit() || text[k] == '.')) {
            if (text[k] == '.') return false
            k--
        }
        return true
    }

    private fun isAbbreviationOrInitial(text: CharSequence, dotIndex: Int): Boolean {
        var start = dotIndex - 1
        while (start >= 0 && text[start].isLetter()) start--
        val word = text.subSequence(start + 1, dotIndex).toString()
        if (word.isEmpty()) return false
        if (word.length == 1) return true
        return word.lowercase(Locale.ROOT) in ABBREVIATIONS
    }

    private companion object {
        val CLOSING_CHARS = charArrayOf('"', '\'', '”', '’', '»', ')', ']', '}')

        val ABBREVIATIONS = setOf(
            "sr", "sra", "srs", "sras",
            "dr", "dra", "drs", "dras",
            "prof", "profa", "profs", "profas",
            "eng", "enga", "engs", "engas",
            "ex", "exa", "exs", "exas",
            "etc", "obs", "op", "cit", "cf", "vs",
            "pág", "pag", "págs", "pags",
            "fig", "figs", "art", "arts",
            "av", "rod", "tel", "cel",
        )
    }
}
