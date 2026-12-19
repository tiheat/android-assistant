package com.tiago.androidassistant.llm

import kotlinx.coroutines.flow.Flow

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
}
