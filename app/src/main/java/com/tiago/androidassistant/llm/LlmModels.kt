package com.tiago.androidassistant.llm

/** Mensagem no formato de chat da API OpenAI-compatible. */
data class ChatMessage(
    val role: String,
    val content: String,
)

/** Fragmento de resposta emitido pelo streaming. */
data class ChatChunk(
    val delta: String,
)

/**
 * Configuração de conexão com o endpoint LLM.
 *
 * [baseUrl] pode vir com ou sem barra final e com ou sem sufixo `/v1`;
 * o [ChatClient] normaliza antes de montar a URL.
 */
data class LlmConfig(
    val baseUrl: String,
    val model: String,
    val apiKey: String? = null,
    val systemPrompt: String? = null,
)

/** Erros tipados do cliente LLM. */
sealed class LlmException(message: String, cause: Throwable? = null) : Exception(message, cause) {
    /** Resposta HTTP não-2xx. [body] é um trecho limitado do corpo. */
    class Http(val status: Int, val body: String) : LlmException(
        buildString {
            append("HTTP ")
            append(status)
            if (body.isNotBlank()) {
                append(": ")
                append(body)
            }
        },
    )

    /** Falha de conexão/leitura (DNS, conexão recusada, socket fechado etc.). */
    class Network(cause: Throwable) : LlmException(
        "Falha de rede: ${cause.message ?: cause.javaClass.simpleName}",
        cause,
    )

    /** Timeout de conexão, escrita ou leitura. */
    class Timeout(cause: Throwable? = null) : LlmException(
        "Tempo esgotado ao aguardar resposta do servidor",
        cause,
    )

    /** Resposta fora do contrato esperado (JSON inválido, URL inválida etc.). */
    class Protocol(message: String, cause: Throwable? = null) : LlmException(message, cause)
}
