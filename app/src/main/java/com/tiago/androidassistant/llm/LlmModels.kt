package com.tiago.androidassistant.llm

/** Mensagem no formato de chat da API OpenAI-compatible. */
data class ChatMessage(
    val role: String,
    val content: String,
)

/** Aviso de que o cliente vai esperar [delayMs] e tentar de novo ([attempt] = nº da nova tentativa). */
data class RetryNotice(val attempt: Int, val delayMs: Long)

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
    /** Teto do turno em ms (ex.: `replyTimeoutMs`): o retry não dorme além dele. Null = padrão da política. */
    val turnBudgetMs: Long? = null,
)

/** Erros tipados do cliente LLM. */
sealed class LlmException(message: String, cause: Throwable? = null) : Exception(message, cause) {
    /**
     * Resposta HTTP não-2xx. [body] é um trecho limitado do corpo, guardado só para
     * diagnóstico/log — nunca vai para [message] nem para a tela.
     */
    class Http(
        val status: Int,
        val body: String,
        /** Valor cru do cabeçalho `Retry-After`, se houver. */
        val retryAfter: String? = null,
    ) : LlmException("HTTP $status") {
        /**
         * Orçamento estourado no LiteLLM (`max_budget` da chave/usuário/time): HTTP 422 com
         * `"type": "budget_exceeded"` — distinto do 429 (rate limit), não passa com o tempo
         * curto. Detectado pelo tipo no corpo (o corpo em si nunca vai para a tela).
         */
        val isBudgetExceeded: Boolean
            get() = body.contains(BUDGET_EXCEEDED_TYPE, ignoreCase = true)

        /** Aviso curto e amigável (pt-BR) para o status, sem expor o corpo da resposta. */
        val userMessage: String
            get() = if (isBudgetExceeded) BUDGET_EXCEEDED_MESSAGE else when (status) {
                401, 403 -> "Chave de API inválida ou sem permissão."
                404 -> "Modelo não encontrado no servidor."
                429 -> "Limite de uso do servidor atingido. Tente novamente em instantes."
                in 500..599 -> "Erro no servidor do LLM. Tente novamente em instantes."
                else -> "Falha na requisição ao servidor (HTTP $status)."
            }

        companion object {
            const val BUDGET_EXCEEDED_TYPE = "budget_exceeded"
            const val BUDGET_EXCEEDED_MESSAGE =
                "Orçamento de uso do LLM esgotado. Aumente o limite (budget) da chave no LiteLLM " +
                    "ou aguarde a renovação do orçamento."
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
