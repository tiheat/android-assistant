package com.tiago.androidassistant.llm

import com.tiago.androidassistant.net.CleartextPolicy
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.boolean
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okio.Buffer
import okio.BufferedSource
import okio.Source
import okio.Timeout
import okio.buffer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Before
import org.junit.Test
import java.io.IOException
import java.net.SocketTimeoutException
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

class OpenAiChatClientEdgeTest {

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

    private fun sseResponse(vararg lines: String): MockResponse = MockResponse()
        .setResponseCode(200)
        .setHeader("Content-Type", "text/event-stream")
        .setBody(lines.joinToString("\n", postfix = "\n"))

    private fun syntheticClient(body: ResponseBody, code: Int = 200): OpenAiChatClient {
        val http = OkHttpClient.Builder()
            .addInterceptor { chain ->
                Response.Builder()
                    .request(chain.request())
                    .protocol(Protocol.HTTP_1_1)
                    .code(code)
                    .message("synthetic")
                    .body(body)
                    .build()
            }
            .build()
        return OpenAiChatClient(http, CleartextPolicy.AllowCleartext)
    }

    private fun responseBody(
        firstBytes: String?,
        failure: IOException,
        failureGate: CountDownLatch? = null,
    ): ResponseBody =
        object : ResponseBody() {
            override fun contentType() = "text/event-stream".toMediaType()
            override fun contentLength() = -1L
            override fun source(): BufferedSource = object : Source {
                private var sent = false
                override fun read(sink: Buffer, byteCount: Long): Long {
                    if (!sent && firstBytes != null) {
                        sent = true
                        sink.writeUtf8(firstBytes)
                        return sink.size
                    }
                    // Espera o coletor consumir o primeiro chunk antes de falhar (sem corrida com o buffer).
                    failureGate?.await(2, TimeUnit.SECONDS)
                    throw failure
                }

                override fun timeout(): Timeout = Timeout.NONE
                override fun close() = Unit
            }.buffer()
        }

    @Test
    fun `valida url e modelo antes de fazer requisicao`() = runBlocking {
        val invalid = listOf(
            LlmConfig(baseUrl = "ftp://example.com", model = "m"),
            LlmConfig(baseUrl = "nao-e-url", model = "m"),
            LlmConfig(baseUrl = "   ", model = "m"),
        )
        for (config in invalid) {
            try {
                client.streamChat(config, listOf(ChatMessage("user", "oi"))).collect { }
                fail("esperava Protocol para ${config.baseUrl}")
            } catch (e: LlmException.Protocol) {
                assertTrue(e.message!!.contains("URL base inválida"))
            }
        }
        try {
            client.streamChat(
                LlmConfig(baseUrl = baseUrl(), model = "   "),
                listOf(ChatMessage("user", "oi")),
            ).collect { }
            fail("esperava Protocol para modelo em branco")
        } catch (e: LlmException.Protocol) {
            assertTrue(e.message!!.contains("Modelo não configurado"))
        }
        assertEquals(0, server.requestCount)
    }

    @Test
    fun `corpo de erro http e truncado em 500 caracteres`() = runBlocking {
        val longBody = "x".repeat(900)
        server.enqueue(MockResponse().setResponseCode(401).setBody(longBody))

        try {
            client.streamChat(
                LlmConfig(baseUrl = baseUrl(), model = "m"),
                listOf(ChatMessage("user", "oi")),
            ).collect { }
            fail("esperava LlmException.Http")
        } catch (e: LlmException.Http) {
            assertEquals(401, e.status)
            assertEquals(500, e.body.length)
            assertEquals("x".repeat(500), e.body)
            assertEquals("HTTP 401", e.message)
        }
    }

    @Test
    fun `trim de modelo api key e system prompt em branco sem cabecalho extra`() = runBlocking {
        server.enqueue(sseResponse("""data: {"choices":[{"delta":{"content":"ok"}}]}""", "data: [DONE]"))

        val chunks = mutableListOf<String>()
        client.streamChat(
            LlmConfig(
                baseUrl = "${baseUrl()}/v1/",
                model = "  gpt-4o  ",
                apiKey = "  sk-abc  ",
                systemPrompt = "   ",
            ),
            listOf(ChatMessage("user", "oi")),
        ).collect { chunks += it.delta }

        assertEquals(listOf("ok"), chunks)
        val request = server.takeRequest(2, TimeUnit.SECONDS)!!
        assertEquals("/v1/chat/completions", request.path)
        assertEquals("Bearer sk-abc", request.getHeader("Authorization"))
        val body = Json.parseToJsonElement(request.body.readUtf8()).jsonObject
        assertEquals("gpt-4o", body["model"]!!.jsonPrimitive.content)
        assertTrue(body["stream"]!!.jsonPrimitive.boolean)
        val messages = body["messages"]!!.jsonArray.map { it.jsonObject }
        assertEquals(1, messages.size)
        assertEquals("user", messages[0]["role"]!!.jsonPrimitive.content)
        assertEquals("oi", messages[0]["content"]!!.jsonPrimitive.content)
    }

    @Test
    fun `stream termina sem DONE e ignora deltas sem conteudo`() = runBlocking {
        server.enqueue(
            sseResponse(
                """data: {"choices":[{"delta":{"content":""}}]}""",
                """data: {"choices":[{"delta":{"role":"assistant"}}]}""",
                """data: {"choices":[]}""",
                """data: {"choices":[{"delta":{"content":"A"}},{"delta":{"content":"ignorado"}}]}""",
                """data: {"choices":[{"delta":{"content":"B"},"finish_reason":"stop"}]}""",
            ),
        )
        val chunks = mutableListOf<String>()
        client.streamChat(
            LlmConfig(baseUrl = baseUrl(), model = "m"),
            listOf(ChatMessage("user", "oi")),
        ).collect { chunks += it.delta }
        assertEquals(listOf("A", "B"), chunks)
    }

    @Test
    fun `stream vazio completa sem emitir chunks`() = runBlocking {
        server.enqueue(MockResponse().setResponseCode(200).setBody(""))
        val chunks = mutableListOf<String>()
        client.streamChat(
            LlmConfig(baseUrl = baseUrl(), model = "m"),
            listOf(ChatMessage("user", "oi")),
        ).collect { chunks += it.delta }
        assertTrue(chunks.isEmpty())
    }

    @Test
    fun `erro de leitura no meio do stream vira Network preservando o que chegou`() = runBlocking {
        val gate = CountDownLatch(1)
        val body = responseBody(
            firstBytes = """data: {"choices":[{"delta":{"content":"oi"}}]}""" + "\n",
            failure = IOException("conexão caiu no meio do stream"),
            failureGate = gate,
        )
        val failing = syntheticClient(body)
        val chunks = mutableListOf<String>()
        try {
            failing.streamChat(
                LlmConfig(baseUrl = baseUrl(), model = "m"),
                listOf(ChatMessage("user", "oi")),
            ).collect {
                chunks += it.delta
                gate.countDown()
            }
            fail("esperava LlmException.Network")
        } catch (e: LlmException.Network) {
            assertEquals(listOf("oi"), chunks)
            assertTrue(e.cause is IOException)
            assertTrue(e.message!!.contains("conexão caiu"))
        }
    }

    @Test
    fun `timeout no meio da leitura vira Timeout`() = runBlocking {
        val gate = CountDownLatch(1)
        val body = responseBody(
            firstBytes = """data: {"choices":[{"delta":{"content":"oi"}}]}""" + "\n",
            failure = SocketTimeoutException("read timed out"),
            failureGate = gate,
        )
        val failing = syntheticClient(body)
        val chunks = mutableListOf<String>()
        try {
            failing.streamChat(
                LlmConfig(baseUrl = baseUrl(), model = "m"),
                listOf(ChatMessage("user", "oi")),
            ).collect {
                chunks += it.delta
                gate.countDown()
            }
            fail("esperava LlmException.Timeout")
        } catch (e: LlmException.Timeout) {
            assertEquals(listOf("oi"), chunks)
            assertTrue(e.message!!.contains("Tempo esgotado"))
        }
    }

    @Test
    fun `falha ao ler corpo de erro http vira Http com corpo vazio`() = runBlocking {
        val body = responseBody(
            firstBytes = null,
            failure = IOException("corpo quebrado"),
        )
        val failing = syntheticClient(body, code = 503)
        try {
            failing.streamChat(
                LlmConfig(baseUrl = baseUrl(), model = "m"),
                listOf(ChatMessage("user", "oi")),
            ).collect { }
            fail("esperava LlmException.Http")
        } catch (e: LlmException.Http) {
            assertEquals(503, e.status)
            assertEquals("", e.body)
            assertFalse(e.message!!.contains("corpo quebrado"))
        }
    }

    @Test
    fun `extractSseData aceita crlf e campos data vazios`() {
        assertEquals("""{"a":1}""", OpenAiChatClient.extractSseData("data: {\"a\":1}\r"))
        assertNull(OpenAiChatClient.extractSseData("data:"))
        assertNull(OpenAiChatClient.extractSseData("   "))
        assertNull(OpenAiChatClient.extractSseData("retry: 1000"))
        assertEquals("x", OpenAiChatClient.extractSseData("  data: x  "))
    }
}
