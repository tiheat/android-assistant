package com.tiago.androidassistant.llm

import com.tiago.androidassistant.net.CleartextPolicy
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.boolean
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.SocketPolicy
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Before
import org.junit.Test
import java.util.concurrent.TimeUnit

class OpenAiChatClientTest {

    private lateinit var server: MockWebServer
    private lateinit var client: OpenAiChatClient

    @Before
    fun setUp() {
        server = MockWebServer()
        server.start()
        client = OpenAiChatClient(cleartextPolicy = CleartextPolicy.AllowCleartext)
    }

    @After
    fun tearDown() {
        server.shutdown()
    }

    private fun baseUrl(): String = "http://${server.hostName}:${server.port}"

    private fun sseBody(vararg lines: String): String = lines.joinToString("\n", postfix = "\n")

    private fun sseResponse(vararg lines: String): MockResponse = MockResponse()
        .setResponseCode(200)
        .setHeader("Content-Type", "text/event-stream")
        .setBody(sseBody(*lines))

    @Test
    fun `streams multiple chunks until DONE and sends expected request`() = runBlocking {
        server.enqueue(
            sseResponse(
                """data: {"id":"1","choices":[{"index":0,"delta":{"role":"assistant"}}]}""",
                "",
                """data: {"choices":[{"index":0,"delta":{"content":"Olá"}}]}""",
                ": keepalive",
                "event: message",
                "",
                """data: {"choices":[{"index":0,"delta":{"content":" mundo"}}]}""",
                """data: {"choices":[{"index":0,"delta":{"content":"!"},"finish_reason":"stop"}]}""",
                "data: [DONE]",
                "",
                """data: {"choices":[{"delta":{"content":"ignorado"}}]}""",
            ),
        )

        val config = LlmConfig(
            baseUrl = baseUrl(),
            model = "gpt-test",
            apiKey = "sk-test-key",
            systemPrompt = "Seja breve.",
        )
        val chunks = client.streamChat(
            config,
            listOf(ChatMessage("user", "Oi")),
        ).toList()

        assertEquals(listOf("Olá", " mundo", "!"), chunks.map { it.delta })

        val request = server.takeRequest(2, TimeUnit.SECONDS)!!
        assertEquals("POST", request.method)
        assertEquals("/v1/chat/completions", request.path)
        assertEquals("Bearer sk-test-key", request.getHeader("Authorization"))
        assertEquals("text/event-stream", request.getHeader("Accept"))

        val body = Json.parseToJsonElement(request.body.readUtf8()).jsonObject
        assertEquals("gpt-test", body["model"]!!.jsonPrimitive.content)
        assertTrue(body["stream"]!!.jsonPrimitive.boolean)
        val messages = body["messages"]!!.jsonArray.map { it.jsonObject }
        assertEquals(2, messages.size)
        assertEquals("system", messages[0]["role"]!!.jsonPrimitive.content)
        assertEquals("Seja breve.", messages[0]["content"]!!.jsonPrimitive.content)
        assertEquals("user", messages[1]["role"]!!.jsonPrimitive.content)
        assertEquals("Oi", messages[1]["content"]!!.jsonPrimitive.content)
    }

    @Test
    fun `omits Authorization header when api key is blank`() = runBlocking {
        server.enqueue(sseResponse("""data: {"choices":[{"delta":{"content":"ok"}}]}""", "data: [DONE]"))

        val chunks = client.streamChat(
            LlmConfig(baseUrl = baseUrl(), model = "m", apiKey = "  "),
            listOf(ChatMessage("user", "oi")),
        ).toList()

        assertEquals(listOf("ok"), chunks.map { it.delta })
        val request = server.takeRequest(2, TimeUnit.SECONDS)!!
        assertNull(request.getHeader("Authorization"))
    }

    @Test
    fun `handles baseUrl with and without v1 and trailing slash`() = runBlocking {
        val variants = listOf(
            baseUrl(),
            "${baseUrl()}/",
            "${baseUrl()}/v1",
            "${baseUrl()}/v1/",
        )
        variants.forEach { base ->
            server.enqueue(sseResponse("""data: {"choices":[{"delta":{"content":"x"}}]}""", "data: [DONE]"))
            val chunks = client.streamChat(
                LlmConfig(baseUrl = base, model = "m"),
                listOf(ChatMessage("user", "oi")),
            ).toList()
            assertEquals(listOf("x"), chunks.map { it.delta })
            val request = server.takeRequest(2, TimeUnit.SECONDS)!!
            assertEquals("base=$base", "/v1/chat/completions", request.path)
        }
    }

    @Test
    fun `normalizes chat completions url`() {
        assertEquals(
            "http://example.com/v1/chat/completions",
            OpenAiChatClient.chatCompletionsUrl(
                "http://example.com",
                CleartextPolicy.AllowCleartext,
            ),
        )
        assertEquals(
            "http://example.com/v1/chat/completions",
            OpenAiChatClient.chatCompletionsUrl(
                "http://example.com/",
                CleartextPolicy.AllowCleartext,
            ),
        )
        assertEquals(
            "http://example.com/v1/chat/completions",
            OpenAiChatClient.chatCompletionsUrl(
                "http://example.com/v1",
                CleartextPolicy.AllowCleartext,
            ),
        )
        assertEquals(
            "http://example.com/v1/chat/completions",
            OpenAiChatClient.chatCompletionsUrl(
                "  http://example.com/v1/  ",
                CleartextPolicy.AllowCleartext,
            ),
        )
        assertEquals(
            "https://example.com/proxy/v1/chat/completions",
            OpenAiChatClient.chatCompletionsUrl("https://example.com/proxy"),
        )
        assertNull(OpenAiChatClient.chatCompletionsUrl("http://example.com"))
        assertNull(OpenAiChatClient.chatCompletionsUrl(""))
        assertNull(OpenAiChatClient.chatCompletionsUrl("nao-e-url"))
        assertNull(OpenAiChatClient.chatCompletionsUrl("ftp://example.com"))
    }

    @Test
    fun `release rejects http before any network request`() = runBlocking {
        val releaseClient = OpenAiChatClient(cleartextPolicy = CleartextPolicy.HttpsOnly)
        try {
            releaseClient.streamChat(
                LlmConfig(baseUrl = baseUrl(), model = "m"),
                listOf(ChatMessage("user", "oi")),
            ).toList()
            fail("deveria ter lançado LlmException.Protocol")
        } catch (e: LlmException.Protocol) {
            assertTrue(e.message!!.contains("https://"))
        }
        assertEquals(0, server.requestCount)
    }

    @Test
    fun `throws typed Http error with status and body on non 2xx`() = runBlocking {
        server.enqueue(
            MockResponse()
                .setResponseCode(401)
                .setBody("""{"error":{"message":"invalid api key"}}"""),
        )

        try {
            client.streamChat(
                LlmConfig(baseUrl = baseUrl(), model = "m", apiKey = "bad"),
                listOf(ChatMessage("user", "oi")),
            ).toList()
            fail("deveria ter lançado LlmException.Http")
        } catch (e: LlmException.Http) {
            assertEquals(401, e.status)
            assertTrue(e.body.contains("invalid api key"))
            assertFalse("corpo não entra na mensagem", e.message!!.contains("invalid api key"))
        }
    }

    @Test
    fun `error event no meio do SSE vira Stream preservando os chunks anteriores`() = runBlocking {
        server.enqueue(
            sseResponse(
                """data: {"choices":[{"delta":{"content":"Olá"}}]}""",
                """data: {"error":{"message":"modelo sobrecarregado","type":"server_error","code":503}}""",
                """data: {"choices":[{"delta":{"content":"ignorado"}}]}""",
                "data: [DONE]",
            ).throttleBody(64, 100, TimeUnit.MILLISECONDS),
        )

        val chunks = mutableListOf<String>()
        try {
            client.streamChat(
                LlmConfig(baseUrl = baseUrl(), model = "m"),
                listOf(ChatMessage("user", "oi")),
            ).collect { chunks += it.delta }
            fail("deveria ter lançado LlmException.Stream")
        } catch (e: LlmException.Stream) {
            assertEquals(listOf("Olá"), chunks)
            assertEquals("modelo sobrecarregado", e.message)
        }
    }

    @Test
    fun `finish reason length vira Stream depois do conteudo parcial`() = runBlocking {
        server.enqueue(
            sseResponse(
                """data: {"choices":[{"delta":{"content":"parcial"},"finish_reason":"length"}]}""",
                "data: [DONE]",
            ),
        )

        val chunks = mutableListOf<String>()
        try {
            client.streamChat(
                LlmConfig(baseUrl = baseUrl(), model = "m"),
                listOf(ChatMessage("user", "oi")),
            ).collect { chunks += it.delta }
            fail("deveria ter lançado LlmException.Stream")
        } catch (e: LlmException.Stream) {
            assertTrue(e.message!!.contains("truncada"))
        }
    }

    @Test
    fun `finish reason content_filter vira Stream`() = runBlocking {
        server.enqueue(
            sseResponse(
                """data: {"choices":[{"delta":{},"finish_reason":"content_filter"}]}""",
                "data: [DONE]",
            ),
        )

        try {
            client.streamChat(
                LlmConfig(baseUrl = baseUrl(), model = "m"),
                listOf(ChatMessage("user", "oi")),
            ).toList()
            fail("deveria ter lançado LlmException.Stream")
        } catch (e: LlmException.Stream) {
            assertTrue(e.message!!.contains("filtro"))
        }
    }

    @Test
    fun `error event sem message usa type e code como fallback`() = runBlocking {
        server.enqueue(
            sseResponse("""data: {"error":{"type":"server_error","code":503}}"""),
        )

        try {
            client.streamChat(
                LlmConfig(baseUrl = baseUrl(), model = "m"),
                listOf(ChatMessage("user", "oi")),
            ).toList()
            fail("deveria ter lançado LlmException.Stream")
        } catch (e: LlmException.Stream) {
            assertEquals("server_error 503", e.message)
        }
    }

    @Test
    fun `error event vazio usa mensagem padrao`() = runBlocking {
        server.enqueue(sseResponse("""data: {"error":{}}"""))

        try {
            client.streamChat(
                LlmConfig(baseUrl = baseUrl(), model = "m"),
                listOf(ChatMessage("user", "oi")),
            ).toList()
            fail("deveria ter lançado LlmException.Stream")
        } catch (e: LlmException.Stream) {
            assertEquals("Erro no servidor durante a resposta", e.message)
        }
    }

    @Test
    fun `throws typed Http error with empty body on server error`() = runBlocking {
        server.enqueue(MockResponse().setResponseCode(500).setBody(""))

        try {
            client.streamChat(
                LlmConfig(baseUrl = baseUrl(), model = "m"),
                listOf(ChatMessage("user", "oi")),
            ).toList()
            fail("deveria ter lançado LlmException.Http")
        } catch (e: LlmException.Http) {
            assertEquals(500, e.status)
            assertTrue(e.body.isEmpty())
        }
    }

    @Test
    fun `throws typed Protocol error on invalid SSE json`() = runBlocking {
        server.enqueue(sseResponse("data: {nao-e-json}"))

        try {
            client.streamChat(
                LlmConfig(baseUrl = baseUrl(), model = "m"),
                listOf(ChatMessage("user", "oi")),
            ).toList()
            fail("deveria ter lançado LlmException.Protocol")
        } catch (e: LlmException.Protocol) {
            assertEquals("O servidor enviou uma resposta inválida.", e.message)
            assertFalse(e.message!!.contains("nao-e-json"))
            assertEquals("Evento SSE inválido: {nao-e-json}", e.diagnostic)
        }
    }

    @Test
    fun `throws typed Network error when server is unreachable`() = runBlocking {
        val unreachableUrl = baseUrl()
        server.shutdown()

        try {
            client.streamChat(
                LlmConfig(baseUrl = unreachableUrl, model = "m"),
                listOf(ChatMessage("user", "oi")),
            ).toList()
            fail("deveria ter lançado LlmException.Network")
        } catch (e: LlmException.Network) {
            assertTrue(e.message!!.contains("Falha de rede"))
        }
    }

    @Test
    fun `throws typed Timeout error when server does not respond`() = runBlocking {
        server.enqueue(MockResponse().setSocketPolicy(SocketPolicy.NO_RESPONSE))
        val fastTimeouts = OkHttpClient.Builder()
            .connectTimeout(300, TimeUnit.MILLISECONDS)
            .readTimeout(300, TimeUnit.MILLISECONDS)
            .writeTimeout(300, TimeUnit.MILLISECONDS)
            .build()
        val timeoutClient = OpenAiChatClient(
            fastTimeouts,
            CleartextPolicy.AllowCleartext,
        )

        try {
            timeoutClient.streamChat(
                LlmConfig(baseUrl = baseUrl(), model = "m"),
                listOf(ChatMessage("user", "oi")),
            ).toList()
            fail("deveria ter lançado LlmException.Timeout")
        } catch (e: LlmException.Timeout) {
            assertTrue(e.message!!.contains("Tempo esgotado"))
        }
    }

    @Test
    fun `cancelling flow cancels in-flight request`() = runBlocking {
        val firstLine = """data: {"choices":[{"delta":{"content":"oi"}}]}"""
        val slowBody = buildString {
            append(firstLine).append("\n\n")
            repeat(200) { append(": ").append("x".repeat(60)).append("\n") }
        }
        server.enqueue(
            MockResponse()
                .setResponseCode(200)
                .setHeader("Content-Type", "text/event-stream")
                .setBody(slowBody)
                .throttleBody(64, 200, TimeUnit.MILLISECONDS),
        )

        val startedAt = System.nanoTime()
        val chunk = withTimeout(3_000) {
            client.streamChat(
                LlmConfig(baseUrl = baseUrl(), model = "m"),
                listOf(ChatMessage("user", "oi")),
            ).first()
        }
        val elapsedMs = (System.nanoTime() - startedAt) / 1_000_000

        assertEquals("oi", chunk.delta)
        // Se o cancelamento não abortasse a leitura, o corpo lento (~12s) prenderia o first().
        assertTrue("first() demorou ${elapsedMs}ms", elapsedMs < 2_000)
        assertFalse(server.takeRequest(2, TimeUnit.SECONDS) == null)
    }

    @Test
    fun `extracts data from sse lines and ignores others`() {
        assertEquals("""{"a":1}""", OpenAiChatClient.extractSseData("""data: {"a":1}"""))
        assertEquals("[DONE]", OpenAiChatClient.extractSseData("data: [DONE]"))
        assertEquals("x", OpenAiChatClient.extractSseData("data:x"))
        assertNull(OpenAiChatClient.extractSseData(""))
        assertNull(OpenAiChatClient.extractSseData(": comentário"))
        assertNull(OpenAiChatClient.extractSseData("event: message"))
        assertNull(OpenAiChatClient.extractSseData("data:   "))
    }

    @Test
    fun `default client does not follow redirects that change protocol`() {
        assertFalse(OpenAiChatClient.defaultHttpClient().followSslRedirects)
    }

    @Test
    fun `redirect to another protocol is not followed and keeps the key on the original request`() = runBlocking {
        // Same host, outro protocolo: o OkHttp reenviaria o Authorization se seguisse.
        server.enqueue(
            MockResponse()
                .setResponseCode(302)
                .setHeader("Location", "https://${server.hostName}:${server.port}/v1/chat/completions"),
        )
        try {
            client.streamChat(
                LlmConfig(baseUrl = baseUrl(), model = "m", apiKey = "sk-secret"),
                listOf(ChatMessage("user", "oi")),
            ).toList()
            fail("deveria ter lançado LlmException.Http")
        } catch (e: LlmException.Http) {
            assertEquals(302, e.status)
        }
        assertEquals("só o pedido original, sem seguir o redirect", 1, server.requestCount)
    }
}
