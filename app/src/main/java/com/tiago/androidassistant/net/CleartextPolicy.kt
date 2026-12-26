package com.tiago.androidassistant.net

import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull

/**
 * Política de tráfego remoto do app.
 *
 * Em release só HTTPS é permitido ([HttpsOnly]); o build debug pode usar [AllowCleartext]
 * para desenvolvimento com LiteLLM local (`http://host:4000`). O manifest de release também
 * bloqueia cleartext no sistema (`usesCleartextTraffic="false"`).
 */
data class CleartextPolicy(val allowCleartext: Boolean = false) {
    fun isCleartext(url: HttpUrl): Boolean = url.scheme == "http"

    fun allows(url: HttpUrl): Boolean =
        url.scheme == "https" || (allowCleartext && isCleartext(url))

    companion object {
        val HttpsOnly = CleartextPolicy(allowCleartext = false)
        val AllowCleartext = CleartextPolicy(allowCleartext = true)

        const val CLEARTEXT_NOT_ALLOWED_MESSAGE =
            "HTTP sem criptografia não é permitido. Use uma URL https://."
    }
}

/**
 * Monta endpoints OpenAI-compatible (LLM, TTS e STT) a partir da URL base configurada,
 * aplicando a mesma política de HTTPS em release.
 */
object OpenAiEndpoints {
    private const val V1 = "v1"
    private const val CHAT_COMPLETIONS = "chat/completions"
    private const val AUDIO_SPEECH = "audio/speech"
    private const val AUDIO_TRANSCRIPTIONS = "audio/transcriptions"
    private const val MCP_TOOLS_CALL = "mcp-rest/tools/call"

    fun chatCompletions(
        baseUrl: String,
        policy: CleartextPolicy = CleartextPolicy.HttpsOnly,
    ): String? = resolve(baseUrl, CHAT_COMPLETIONS, policy)

    fun audioSpeech(
        baseUrl: String,
        policy: CleartextPolicy = CleartextPolicy.HttpsOnly,
    ): String? = resolve(baseUrl, AUDIO_SPEECH, policy)

    fun audioTranscriptions(
        baseUrl: String,
        policy: CleartextPolicy = CleartextPolicy.HttpsOnly,
    ): String? = resolve(baseUrl, AUDIO_TRANSCRIPTIONS, policy)

    /**
     * Busca web exposta pelo LiteLLM (`/v1/search/{tool}`, ex.: `perplexity_search`; ADR 0024).
     * [tool] inválido (vazio ou com `/`) devolve null.
     */
    fun search(
        baseUrl: String,
        tool: String,
        policy: CleartextPolicy = CleartextPolicy.HttpsOnly,
    ): String? {
        val name = tool.trim()
        if (name.isEmpty() || '/' in name) return null
        return resolve(baseUrl, "search/$name", policy)
    }

    /**
     * Execução de ferramenta MCP no LiteLLM (`/mcp-rest/tools/call`, fora de `/v1`; ADR 0024). Uma
     * base que termina em `/v1` perde o sufixo.
     */
    fun mcpToolsCall(
        baseUrl: String,
        policy: CleartextPolicy = CleartextPolicy.HttpsOnly,
    ): String? = resolve(baseUrl, MCP_TOOLS_CALL, policy, underV1 = false)

    /**
     * Normaliza [baseUrl] (com/sem barra final, com/sem sufixo `/v1`) e acrescenta [path]
     * sob `/v1` com [HttpUrl.newBuilder] (ou na raiz da base, sem `/v1`, com [underV1] falso).
     * Retorna null para URL inválida, com query/fragment ou cleartext fora da política.
     */
    fun resolve(
        baseUrl: String,
        path: String,
        policy: CleartextPolicy = CleartextPolicy.HttpsOnly,
        underV1: Boolean = true,
    ): String? {
        val normalized = baseUrl.trim().trimEnd('/')
        if (normalized.isEmpty()) return null
        val parsed = normalized.toHttpUrlOrNull() ?: return null
        if (parsed.scheme != "http" && parsed.scheme != "https") return null
        if (parsed.host.isBlank()) return null
        if (parsed.encodedQuery != null || parsed.encodedFragment != null) return null
        if (!policy.allows(parsed)) return null
        val builder = parsed.newBuilder()
        val baseSegments = parsed.pathSegments.filter { it.isNotEmpty() }
        if (underV1) {
            if (baseSegments.lastOrNull() != V1) builder.addPathSegment(V1)
        } else if (baseSegments.lastOrNull() == V1) {
            builder.encodedPath("/")
            baseSegments.dropLast(1).forEach { builder.addPathSegment(it) }
        }
        path.split('/').filter { it.isNotEmpty() }.forEach { builder.addPathSegment(it) }
        return builder.build().toString()
    }
}
