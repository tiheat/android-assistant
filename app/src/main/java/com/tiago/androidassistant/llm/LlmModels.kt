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
    /**
     * Resposta HTTP não-2xx. [body] é um trecho limitado do corpo, guardado só para
     * diagnóstico/log — nunca vai para [message] nem para a tela.
     */
    class Http(val status: Int, val body: String) : LlmException("HTTP $status") {
        /** Aviso curto e amigável (pt-BR) para o status, sem expor o corpo da resposta. */
        val userMessage: String
            get() = when (status) {
                401, 403 -> "Chave de API inválida ou sem permissão."
                404 -> "Modelo não encontrado no servidor."
                429 -> "Limite de uso do servidor atingido. Tente novamente em instantes."
                in 500..599 -> "Erro no servidor do LLM. Tente novamente em instantes."
                else -> "Falha na requisição ao servidor (HTTP $status)."
            }
    }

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

    /**
     * Resposta fora do contrato esperado (JSON inválido, URL inválida etc.).
     * [diagnostic] guarda um detalhe bruto (ex.: trecho SSE) só para log em build debug;
     * nunca entra em [message] nem é exibido.
     */
    class Protocol(
        message: String,
        cause: Throwable? = null,
        val diagnostic: String? = null,
    ) : LlmException(message, cause)

    /**
     * Erro reportado pelo servidor no meio do stream SSE (`data: {"error":...}`) ou
     * `finish_reason` diferente de `stop` (ex.: `length`, `content_filter`).
     */
    class Stream(message: String) : LlmException(message)
}
