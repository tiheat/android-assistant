package com.tiago.androidassistant.ui.settings

import com.tiago.androidassistant.llm.ChatMessage
import com.tiago.androidassistant.llm.LlmConfig
import com.tiago.androidassistant.llm.LlmException
import com.tiago.androidassistant.llm.OpenAiChatClient
import com.tiago.androidassistant.net.CleartextPolicy
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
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
    fun `testar conexao pelo cliente real nao expoe corpo HTTP no aviso`() = runBlocking {
        val server = MockWebServer()
        server.start()
        try {
            server.enqueue(
                MockResponse()
                    .setResponseCode(401)
                    .setBody("""{"error":{"message":"sk-mascarada em http://interno.local"}}"""),
            )
            val error = runCatching {
                withTimeout(5_000) {
                    OpenAiChatClient(cleartextPolicy = CleartextPolicy.AllowCleartext).streamChat(
                        LlmConfig("http://${server.hostName}:${server.port}", "m"),
                        listOf(ChatMessage("user", "Responda apenas: ok")),
                    ).first()
                }
            }.exceptionOrNull()
            assertNotNull(error)
            val message = settingsErrorMessage(error!!)
            assertEquals("Chave de API inválida ou sem permissão.", message)
            assertFalse(message.contains("sk-mascarada"))
            assertFalse(message.contains("interno.local"))
        } finally {
            server.shutdown()
        }
    }

    @Test
    fun `testar conexao pelo cliente real nao expoe SSE invalido no aviso`() = runBlocking {
        val server = MockWebServer()
        server.start()
        try {
            server.enqueue(
                MockResponse()
                    .setResponseCode(200)
                    .setHeader("Content-Type", "text/event-stream")
                    .setBody("data: {nao-e-json}\n"),
            )
            val error = runCatching {
                withTimeout(5_000) {
                    OpenAiChatClient(cleartextPolicy = CleartextPolicy.AllowCleartext).streamChat(
                        LlmConfig("http://${server.hostName}:${server.port}", "m"),
                        listOf(ChatMessage("user", "Responda apenas: ok")),
                    ).first()
                }
            }.exceptionOrNull()
            assertNotNull(error)
            val message = settingsErrorMessage(error!!)
            assertEquals("O servidor enviou uma resposta inválida.", message)
            assertFalse(message.contains("nao-e-json"))
        } finally {
            server.shutdown()
        }
    }

    @Test
    fun `outros erros mantem a mensagem`() {
        assertEquals(
            "Tempo esgotado ao aguardar resposta do servidor",
            settingsErrorMessage(LlmException.Timeout()),
        )
    }
}
