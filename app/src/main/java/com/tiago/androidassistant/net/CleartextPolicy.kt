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
     * Normaliza [baseUrl] (com/sem barra final, com/sem sufixo `/v1`) e acrescenta [path]
     * sob `/v1` com [HttpUrl.newBuilder]. Retorna null para URL inválida, com query/fragment
     * ou cleartext fora da política.
     */
    fun resolve(
        baseUrl: String,
        path: String,
        policy: CleartextPolicy = CleartextPolicy.HttpsOnly,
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
        if (baseSegments.lastOrNull() != V1) builder.addPathSegment(V1)
        path.split('/').filter { it.isNotEmpty() }.forEach { builder.addPathSegment(it) }
        return builder.build().toString()
    }
}
