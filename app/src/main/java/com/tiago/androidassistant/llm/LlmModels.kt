package com.tiago.androidassistant.llm

import kotlinx.serialization.json.JsonObject

/**
 * Mensagem no formato de chat da API OpenAI-compatible.
 *
 * Com ferramentas (ADR 0024): a resposta do assistente que pede ferramentas leva [toolCalls]
 * (o [content] pode ficar vazio) e cada resultado volta como mensagem [ROLE_TOOL] com
 * [toolCallId] apontando para o pedido. Essas mensagens só existem dentro de um turno; o
 * histórico entre turnos guarda só o texto (pergunta + resposta final).
 */
data class ChatMessage(
    val role: String,
    val content: String,
    val toolCalls: List<ToolCall> = emptyList(),
    val toolCallId: String? = null,
) {
    companion object {
        const val ROLE_TOOL = "tool"
    }
}

/**
 * Pedido de ferramenta do modelo, já montado a partir dos pedaços do SSE. [arguments] é o JSON
 * cru que o modelo escreveu (pode ser inválido: quem executa valida).
 */
data class ToolCall(
    val id: String,
    val name: String,
    val arguments: String,
)

/** Ferramenta oferecida ao modelo no request (`tools`). */
sealed interface ToolDefinition {
    /** Função local do app (`type: function`), executada pelo próprio app. */
    data class Function(
        val name: String,
        val description: String,
        /** JSON Schema dos argumentos. */
        val parameters: JsonObject,
    ) : ToolDefinition

    /**
     * Servidor MCP do LiteLLM (`type: mcp`). Com [requireApproval] `always` o LiteLLM devolve os
     * `tool_calls` ao app em vez de executar (a guarda do app decide). [allowedTools] vazio = não
     * filtra no request.
     */
    data class Mcp(
        val serverLabel: String,
        val serverUrl: String = "litellm_proxy/mcp/$serverLabel",
        val requireApproval: String = "always",
        val allowedTools: List<String> = emptyList(),
    ) : ToolDefinition
}

/** Evento do streaming com ferramentas ([ChatClient.streamEvents]). */
sealed interface ChatEvent {
    /** Fragmento de texto da resposta. */
    data class Text(val delta: String) : ChatEvent

    /** O modelo encerrou a volta pedindo estas ferramentas (`finish_reason=tool_calls`). */
    data class ToolCalls(val calls: List<ToolCall>) : ChatEvent
}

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
    /**
     * Sessão da conversa no LiteLLM (`litellm_session_id`, ADR 0024): agrupa os pedidos de uma
     * conversa e vira o cabeçalho de sessão exigido por alguns provedores. Null = o cliente gera
     * um id avulso para o pedido.
     */
    val sessionId: String? = null,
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
