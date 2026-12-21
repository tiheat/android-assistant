package com.tiago.androidassistant.audio.wake

import android.content.Context
import java.io.File
import java.io.IOException

/** Uma linha do keywords.txt do sherpa-onnx KWS. */
data class KeywordEntry(
    /** Tokens BPE do modelo (ex.: `▁HE`, `Y`, `▁JA`, …). */
    val tokens: List<String>,
    /** `:x` — boost do keyword; `null` = `KwsConfig.keywordsScore`. */
    val boost: Float? = null,
    /** `#y` — limiar de disparo; `null` = `KwsConfig.keywordsThreshold`. */
    val threshold: Float? = null,
    /** `@nome` — o que o spotter devolve em `keyword`; `null` = os tokens juntos. */
    val name: String? = null,
)

/**
 * Keywords da wake word, empacotados em `assets/wake/keywords.txt`.
 *
 * O arquivo foi gerado com o CLI oficial (sherpa-onnx 2.0.4, mesma versão do AAR) a
 * partir do `bpe.model` + `tokens.txt` do modelo gigaspeech-3.3M:
 *
 * ```
 * echo 'HEY JARVIS :1.5 #0.25 @HEY_JARVIS' > keywords_raw.txt
 * uvx --python 3.12 --from sherpa-onnx==2.0.4 --with sentencepiece --with pypinyin --with click \
 *   sherpa-onnx-cli text2token --tokens tokens.txt --tokens-type bpe --bpe-model bpe.model \
 *   keywords_raw.txt keywords.txt
 * ```
 *
 * Saída: `▁HE Y ▁JA R VI S :1.5 #0.25 @HEY_JARVIS`. Para trocar a palavra ou calibrar
 * falsos positivos, ajuste `:boost` (maior = dispara mais fácil) e `#threshold`
 * (maior = mais exigente) e regenere. O formato não aceita comentários.
 */
object WakeKeywords {
    const val ASSET_PATH = "wake/keywords.txt"

    /** Nome devolvido pelo spotter para "HEY JARVIS". */
    const val HEY_JARVIS = "HEY_JARVIS"

    /** Faz o parse do keywords.txt (linhas vazias são ignoradas). */
    fun parse(text: String): List<KeywordEntry> = text.lineSequence()
        .map { it.trim() }
        .filter { it.isNotEmpty() }
        .map(::parseLine)
        .toList()

    fun parseLine(line: String): KeywordEntry {
        val tokens = mutableListOf<String>()
        var boost: Float? = null
        var threshold: Float? = null
        var name: String? = null
        for (part in line.trim().split(Regex("\\s+"))) {
            when {
                part.startsWith(":") -> boost = part.drop(1).toFloatOrNull()
                    ?: throw IllegalArgumentException("boost inválido: $part")
                part.startsWith("#") -> threshold = part.drop(1).toFloatOrNull()
                    ?: throw IllegalArgumentException("threshold inválido: $part")
                part.startsWith("@") -> name = part.drop(1).ifEmpty {
                    throw IllegalArgumentException("nome vazio em: $line")
                }
                else -> {
                    require(name == null && boost == null && threshold == null) {
                        "token depois dos parâmetros em: $line"
                    }
                    tokens += part
                }
            }
        }
        require(tokens.isNotEmpty()) { "keyword sem tokens: $line" }
        return KeywordEntry(tokens, boost, threshold, name)
    }

    /**
     * Copia o keywords.txt do asset para `filesDir/wake/keywords.txt` (o spotter só lê
     * do disco quando os modelos estão em disco). Reescreve só se o conteúdo mudou.
     */
    @Throws(IOException::class)
    fun materialize(context: Context): File {
        val bytes = context.assets.open(ASSET_PATH).use { it.readBytes() }
        val target = File(context.filesDir, ASSET_PATH)
        if (target.isFile && target.readBytes().contentEquals(bytes)) return target
        target.parentFile?.mkdirs()
        val tmp = File(target.path + ".tmp")
        tmp.writeBytes(bytes)
        if (!tmp.renameTo(target)) {
            tmp.delete()
            throw IOException("Falha ao gravar ${target.path}")
        }
        return target
    }
}
