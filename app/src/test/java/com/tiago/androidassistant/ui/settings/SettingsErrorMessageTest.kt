package com.tiago.androidassistant.ui.settings

import com.tiago.androidassistant.llm.LlmException
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test

class SettingsErrorMessageTest {

    @Test
    fun `erro HTTP usa aviso amigavel sem corpo`() {
        val body = """{"error":{"message":"chave sk-mascarada em http://interno.local"}}"""
        val message = settingsErrorMessage(LlmException.Http(401, body))
        assertEquals("Chave de API inválida ou sem permissão.", message)
        assertFalse(message.contains("sk-mascarada"))
        assertFalse(message.contains("interno.local"))
    }

    @Test
    fun `resposta SSE invalida usa mensagem generica sem fragmento bruto`() {
        val raw = """{"quebrado":"sk-mascarada"}"""
        val message = settingsErrorMessage(
            LlmException.Protocol(
                "O servidor enviou uma resposta inválida.",
                diagnostic = "Evento SSE inválido: $raw",
            ),
        )
        assertEquals("O servidor enviou uma resposta inválida.", message)
        assertFalse(message.contains("sk-mascarada"))
    }

    @Test
    fun `outros erros mantem a mensagem`() {
        assertEquals(
            "Tempo esgotado ao aguardar resposta do servidor",
            settingsErrorMessage(LlmException.Timeout()),
        )
    }
}
