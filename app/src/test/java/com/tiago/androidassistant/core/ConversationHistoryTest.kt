package com.tiago.androidassistant.core

import com.tiago.androidassistant.llm.ChatMessage
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ConversationHistoryTest {

    @Test
    fun `comeca vazio e ignora limpeza quando ja vazio`() {
        val history = ConversationHistory(3)
        assertEquals(0, history.size)
        assertTrue(history.messages().isEmpty())
        history.clear()
        assertEquals(0, history.size)
    }

    @Test
    fun `guarda trocas na ordem mais antiga para a mais nova`() {
        val history = ConversationHistory(3)
        history.add("oi", "olá")
        history.add("tudo bem?", "tudo ótimo")

        assertEquals(2, history.size)
        assertEquals(
            listOf(
                ChatMessage(ConversationHistory.ROLE_USER, "oi"),
                ChatMessage(ConversationHistory.ROLE_ASSISTANT, "olá"),
                ChatMessage(ConversationHistory.ROLE_USER, "tudo bem?"),
                ChatMessage(ConversationHistory.ROLE_ASSISTANT, "tudo ótimo"),
            ),
            history.messages(),
        )
    }

    @Test
    fun `mantem apenas as ultimas N trocas completas`() {
        val history = ConversationHistory(2)
        history.add("u1", "a1")
        history.add("u2", "a2")
        history.add("u3", "a3")

        assertEquals(2, history.size)
        assertEquals(
            listOf("u2", "a2", "u3", "a3"),
            history.messages().map { it.content },
        )
    }

    @Test
    fun `maximo zero nao guarda nada`() {
        val history = ConversationHistory(0)
        history.add("u1", "a1")
        history.add("u2", "a2")
        assertEquals(0, history.size)
        assertTrue(history.messages().isEmpty())
    }

    @Test
    fun `clear descarta o contexto`() {
        val history = ConversationHistory(5)
        history.add("u1", "a1")
        history.clear()
        assertEquals(0, history.size)
        assertTrue(history.messages().isEmpty())
        history.add("u2", "a2")
        assertEquals(listOf("u2", "a2"), history.messages().map { it.content })
    }

    @Test
    fun `maximo negativo e rejeitado`() {
        try {
            ConversationHistory(-1)
            throw AssertionError("esperava IllegalArgumentException")
        } catch (_: IllegalArgumentException) {
        }
    }
}
