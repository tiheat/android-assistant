package com.tiago.androidassistant.audio.tts

/**
 * Converte texto de resposta (potencialmente com markdown, emojis, links e
 * símbolos decorativos) em texto simples para o [SpeechSynthesizer].
 *
 * A sanitização é aplicada só na camada de fala: a tela e o histórico da
 * conversa continuam com o texto original do LLM. Emojis e símbolos viram
 * espaço para não colar palavras; pontuação normal de português (vírgula,
 * ponto, interrogação, exclamação, reticências, dois-pontos e ponto e vírgula)
 * é preservada para manter a prosódia.
 */
object SpeechTextSanitizer {

    private val EMOJI_KEYCAP = Regex("[0-9#*]\\uFE0F?\\u20E3")
    private val MARKDOWN_IMAGE = Regex("!\\[[^\\]]*\\]\\([^)]*\\)")
    private val MARKDOWN_LINK = Regex("\\[([^\\]]+)\\]\\([^)]*\\)")
    private val REFERENCE_LINK = Regex("\\[([^\\]]+)\\]\\[[^\\]]*\\]")
    private val AUTOLINK = Regex("<(?:https?://|mailto:)[^>]*>", RegexOption.IGNORE_CASE)
    private val BARE_URL = Regex("(?i)\\b(?:https?://|www\\.|mailto:)\\S+")
    private val HTML_TAG = Regex("</?[A-Za-z][^>]*>")
    private val HORIZONTAL_RULE = Regex("^\\s*(?:[-*_]\\s*){3,}$")
    private val TABLE_SEPARATOR = Regex("^\\s*\\|?\\s*:?-{2,}:?\\s*(?:\\|\\s*:?-{2,}:?\\s*)+\\|?\\s*$")
    private val HEADING = Regex("^\\s{0,3}#{1,6}\\s+")
    private val BLOCKQUOTE = Regex("^\\s*(?:>\\s?)+")
    private val UNORDERED_LIST = Regex("^\\s*[-*+]\\s+")
    private val BULLET_LIST = Regex("^\\s*[•·▪▫◦‣⁃]\\s*")
    private val ORDERED_LIST = Regex("^\\s*\\d{1,3}[.)]\\s+")
    private val TASK_CHECKBOX = Regex("^\\s*\\[[ xX]\\]\\s*")
    private val TRAILING_HEADING_HASHES = Regex("\\s+#+\\s*$")
    private val SPACE_BEFORE_PUNCT = Regex("\\s+([,.;:!?…])")
    private val SPACES = Regex("[\\s\\u00A0\\u2000-\\u200B\\u2028\\u2029]+")

    private const val REMAINING_DECORATIVE = "#^<>{}[]\\@"
    private const val LIST_BULLETS = "•·▪▫◦‣⁃"

    /** Devolve o texto falável; vazio quando não sobra letra ou número. */
    fun sanitize(text: String): String {
        if (text.isBlank()) return ""
        val normalized = text.replace("\r\n", "\n").replace('\r', '\n')
        val joined = StringBuilder()
        for (line in normalized.split('\n')) {
            val cleaned = sanitizeLine(line)
            if (cleaned.isEmpty()) continue
            if (joined.isNotEmpty()) joined.append(' ')
            joined.append(cleaned)
        }
        if (joined.isEmpty()) return ""

        var result = stripEmojisAndDecorativeSymbols(joined.toString())
        result = result.replace(SPACES, " ").trim()
        result = result.replace(SPACE_BEFORE_PUNCT, "$1")
        result = result.replace(SPACES, " ").trim()
        if (result.none { it.isLetterOrDigit() }) return ""
        return result
    }

    private fun sanitizeLine(rawLine: String): String {
        var line = rawLine.trim()
        if (line.isEmpty()) return ""
        if (line.startsWith("```") || line.startsWith("~~~")) return ""
        if (HORIZONTAL_RULE.matches(line) || TABLE_SEPARATOR.matches(line)) return ""

        var changed: Boolean
        do {
            changed = false
            val before = line
            line = line.replace(HEADING, "")
            line = line.replace(BLOCKQUOTE, "")
            line = line.replace(UNORDERED_LIST, "")
            line = line.replace(BULLET_LIST, "")
            line = line.replace(ORDERED_LIST, "")
            line = line.replace(TASK_CHECKBOX, "")
            line = line.replace(TRAILING_HEADING_HASHES, "")
            if (line != before) changed = true
        } while (changed)

        line = EMOJI_KEYCAP.replace(line, " ")
        line = MARKDOWN_IMAGE.replace(line, " ")
        line = MARKDOWN_LINK.replace(line, "$1")
        line = REFERENCE_LINK.replace(line, "$1")
        line = AUTOLINK.replace(line, " ")
        line = BARE_URL.replace(line, " ")
        line = HTML_TAG.replace(line, " ")

        // Ênfase, código inline e riscado: tira as marcas, mantém o texto.
        line = line.replace("**", "").replace("__", "").replace("~~", "")
        line = line.replace("`", "").replace("*", "").replace("_", "").replace("~", "")

        // Tabelas e sobras de markdown/decoração.
        line = line.replace("|", " ")
        line = line.replace("&nbsp;", " ")
        line = line.replace("&amp;", " e ")
        line = line.replace("&lt;", " ").replace("&gt;", " ")
        line = line.replace("&", " e ")
        line = line.replace("—", " ").replace("–", " ")
        for (ch in REMAINING_DECORATIVE) line = line.replace(ch.toString(), " ")
        for (ch in LIST_BULLETS) line = line.replace(ch.toString(), " ")

        return line.trim()
    }

    private fun stripEmojisAndDecorativeSymbols(text: String): String {
        if (text.isEmpty()) return text
        val out = StringBuilder(text.length)
        var i = 0
        while (i < text.length) {
            val codePoint = text.codePointAt(i)
            if (isEmojiOrDecorative(codePoint)) {
                if (out.isNotEmpty() && !out.last().isWhitespace()) out.append(' ')
            } else {
                out.appendCodePoint(codePoint)
            }
            i += Character.charCount(codePoint)
        }
        return out.toString()
    }

    private fun isEmojiOrDecorative(codePoint: Int): Boolean = when {
        codePoint == 0x200D || codePoint == 0x20E3 -> true // ZWJ, keycap
        codePoint in 0xFE00..0xFE0F -> true // seletores de variação
        codePoint in 0xE0020..0xE007F -> true // tags de bandeiras
        codePoint in 0x1F000..0x1FAFF -> true // emojis, pictogramas, bandeiras
        codePoint in 0x2600..0x27BF -> true // símbolos diversos e dingbats
        codePoint in 0x2300..0x23FF -> true // símbolos técnicos (⌚, ⏰…)
        codePoint in 0x2B00..0x2BFF -> true // setas/estrelas suplementares
        codePoint in 0x2190..0x21FF -> true // setas
        codePoint == 0x00A9 || codePoint == 0x00AE || codePoint == 0x2122 || codePoint == 0x2139 -> true
        else -> Character.getType(codePoint).toInt() == Character.OTHER_SYMBOL.toInt()
    }
}
