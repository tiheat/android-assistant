package com.tiago.androidassistant.llm

import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

/** Contrato do cliente de chat com streaming. */
interface ChatClient {
    /**
     * Envia [messages] para o endpoint configurado em [config] e emite os
     * fragmentos de texto conforme chegam.
     *
     * Cancelar a coleta do Flow cancela a chamada HTTP em andamento.
     * Falhas são reportadas como [LlmException].
     */
    fun streamChat(config: LlmConfig, messages: List<ChatMessage>): Flow<ChatChunk>

    /**
     * Igual a [streamChat], avisando por [onRetry] antes de cada espera de retry automático
     * (ADR 0020). Clientes sem retry só delegam.
     */
    fun streamChat(
        config: LlmConfig,
        messages: List<ChatMessage>,
        onRetry: (RetryNotice) -> Unit,
    ): Flow<ChatChunk> = streamChat(config, messages)

    /**
     * Streaming com ferramentas (ADR 0024): oferece [tools] ao modelo e emite o texto
     * ([ChatEvent.Text]) e, se o modelo encerrar pedindo ferramentas, um [ChatEvent.ToolCalls]
     * com os pedidos já montados dos pedaços do SSE. Clientes sem ferramentas só repassam o
     * texto de [streamChat].
     */
    fun streamEvents(
        config: LlmConfig,
        messages: List<ChatMessage>,
        tools: List<ToolDefinition>,
        onRetry: (RetryNotice) -> Unit = {},
    ): Flow<ChatEvent> = streamChat(config, messages, onRetry).map { ChatEvent.Text(it.delta) }
}
