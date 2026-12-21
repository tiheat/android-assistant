package com.tiago.androidassistant.core

import com.tiago.androidassistant.llm.ChatMessage

/**
 * Contexto da conversa enviado ao LLM: só em memória, as últimas [maxExchanges]
 * trocas completas (pergunta + resposta). O system prompt vai à parte, pelo `LlmConfig`.
 */
class ConversationHistory(private val maxExchanges: Int) {
    init {
        require(maxExchanges >= 0) { "maxExchanges deve ser >= 0" }
    }

    private val exchanges = ArrayDeque<Pair<String, String>>()

    val size: Int get() = exchanges.size

    fun add(user: String, assistant: String) {
        if (maxExchanges == 0) return
        exchanges.addLast(user to assistant)
        while (exchanges.size > maxExchanges) exchanges.removeFirst()
    }

    /** Mensagens no formato do chat, da mais antiga para a mais nova. */
    fun messages(): List<ChatMessage> = exchanges.flatMap { (user, assistant) ->
        listOf(ChatMessage(ROLE_USER, user), ChatMessage(ROLE_ASSISTANT, assistant))
    }

    fun clear() = exchanges.clear()

    companion object {
        const val ROLE_USER = "user"
        const val ROLE_ASSISTANT = "assistant"
    }
}
