package com.tiago.androidassistant.ui.assistant

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Rolagem automática da conversa sem desfazer a posição restaurada na rotação (ADR 0032). */
class ConversationScrollTest {

    @Test
    fun `primeira composicao com conversa rola para o fim`() {
        assertTrue(ConversationScroll.shouldScroll(null, count = 3, lastLength = 10))
    }

    @Test
    fun `conversa vazia nao rola`() {
        assertFalse(ConversationScroll.shouldScroll(null, count = 0, lastLength = 0))
    }

    @Test
    fun `recriar a tela com a mesma conversa nao rola`() {
        val saved = ConversationScroll.key(3, 10)
        assertFalse(ConversationScroll.shouldScroll(saved, count = 3, lastLength = 10))
    }

    @Test
    fun `mensagem nova ou resposta crescendo rola`() {
        val saved = ConversationScroll.key(3, 10)
        assertTrue(ConversationScroll.shouldScroll(saved, count = 4, lastLength = 2))
        assertTrue(ConversationScroll.shouldScroll(saved, count = 3, lastLength = 25))
    }
}
