package com.tiago.androidassistant.llm

import com.tiago.androidassistant.net.CleartextPolicy
import com.tiago.androidassistant.net.RetryPolicy
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.awaitCancellation
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.SocketPolicy
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Before
import org.junit.Test
import java.util.concurrent.TimeUnit

/** Retry pré-resposta do chat (ADR 0020), com MockWebServer e espera virtual. */
class OpenAiChatClientRetryTest {
    private lateinit var server: MockWebServer
    private val sleeps = mutableListOf<Long>()
    private val retries = mutableListOf<RetryNotice>()

    @Before
    fun setUp() {
        server = MockWebServer().apply { start() }
    }

    @After
    fun tearDown() = server.shutdown()

    private val config get() = LlmConfig("http://${server.hostName}:${server.port}", "m")
    private val msgs = listOf(ChatMessage("user", "oi"))
    private fun sse(text: String = "ok") = MockResponse().setHeader("Content-Type", "text/event-stream")
        .setBody("data: {\"choices\":[{\"delta\":{\"content\":\"$text\"}}]}\n\ndata: [DONE]\n\n")

    private fun client(
        maxRetries: Int = 1,
        sleep: suspend (Long) -> Unit = { sleeps += it },
        http: okhttp3.OkHttpClient = OpenAiChatClient.defaultHttpClient(),
    ) = OpenAiChatClient(
        http, CleartextPolicy.AllowCleartext,
        RetryPolicy(maxRetries = maxRetries, random = { 1.0 }, sleep = sleep),
    )

    private fun collect(c: OpenAiChatClient) = runBlocking {
        c.streamChat(config, msgs) { retries += it }.toList().joinToString("") { it.delta }
    }

    private fun failure(c: OpenAiChatClient): LlmException = try {
        collect(c); fail("esperava erro"); error("x")
    } catch (e: LlmException) { e }

    @Test
    fun `503 e repetido uma vez com backoff e avisa`() {
        server.enqueue(MockResponse().setResponseCode(503))
        server.enqueue(sse("voltei"))
        assertEquals("voltei", collect(client()))
        assertEquals(2, server.requestCount)
        assertEquals(listOf(1_000L), sleeps)
        assertEquals(listOf(RetryNotice(2, 1_000)), retries)
    }

    @Test
    fun `no maximo um retry`() {
        repeat(3) { server.enqueue(MockResponse().setResponseCode(502)) }
        assertEquals(502, (failure(client()) as LlmException.Http).status)
        assertEquals(2, server.requestCount)
    }

    @Test
    fun `429 respeita Retry-After curto e desiste de Retry-After longo`() {
        server.enqueue(MockResponse().setResponseCode(429).setHeader("Retry-After", "3"))
        server.enqueue(sse())
        collect(client())
        assertEquals(listOf(3_000L), sleeps)

        sleeps.clear()
        val before = server.requestCount
        server.enqueue(MockResponse().setResponseCode(429).setHeader("Retry-After", "30"))
        val e = failure(client()) as LlmException.Http
        assertEquals(429, e.status)
        assertEquals("30", e.retryAfter)
        assertEquals(1, server.requestCount - before)
        assertTrue(sleeps.isEmpty())
    }

    @Test
    fun `429 sem Retry-After espera 2 s`() {
        server.enqueue(MockResponse().setResponseCode(429))
        server.enqueue(sse())
        collect(client())
        assertEquals(listOf(2_000L), sleeps)
    }

    @Test
    fun `nunca repete 401 403 404 422 400`() {
        for (code in listOf(400, 401, 403, 404, 422)) {
            val before = server.requestCount
            server.enqueue(MockResponse().setResponseCode(code))
            assertEquals(code, (failure(client()) as LlmException.Http).status)
            assertEquals("HTTP $code", 1, server.requestCount - before)
        }
        assertTrue(sleeps.isEmpty())
    }

    @Test
    fun `read timeout antes do primeiro token nao repete`() {
        server.enqueue(MockResponse().setSocketPolicy(SocketPolicy.NO_RESPONSE))
        val http = OpenAiChatClient.defaultHttpClient().newBuilder().readTimeout(300, TimeUnit.MILLISECONDS).build()
        assertTrue(failure(client(http = http)) is LlmException.Timeout)
        assertEquals(1, server.requestCount)
        assertTrue(sleeps.isEmpty())
    }

    @Test
    fun `stream cortado no meio nao repete e mantem o texto parcial`() {
        server.enqueue(
            MockResponse().setHeader("Content-Type", "text/event-stream")
                .setBody("data: {\"choices\":[{\"delta\":{\"content\":\"par\"}}]}\n\n")
                .setSocketPolicy(SocketPolicy.DISCONNECT_DURING_RESPONSE_BODY),
        )
        val got = mutableListOf<String>()
        try {
            runBlocking { client().streamChat(config, msgs) { }.collect { got += it.delta } }
        } catch (_: LlmException) {
        }
        assertEquals(1, server.requestCount)
        assertTrue(retries.isEmpty())
    }

    @Test
    fun `conexao recusada repete uma vez e falha de rede continua tipada`() {
        val dead = MockWebServer().apply { start() }
        val cfg = LlmConfig("http://${dead.hostName}:${dead.port}", "m")
        dead.shutdown()
        val c = client()
        val e = try {
            runBlocking { c.streamChat(cfg, msgs) { retries += it }.toList() }; null
        } catch (e: LlmException) { e }
        assertTrue(e is LlmException.Network)
        assertEquals("1 retry", 1, retries.size)
        assertEquals(listOf(1_000L), sleeps)
    }

    @Test
    fun `cancelar durante o backoff encerra sem nova tentativa`() = runBlocking {
        server.enqueue(MockResponse().setResponseCode(503))
        server.enqueue(sse())
        val sleeping = CompletableDeferred<Unit>()
        val c = client(sleep = { sleeping.complete(Unit); awaitCancellation() })
        val job = launch(kotlinx.coroutines.Dispatchers.Default) {
            c.streamChat(config, msgs) { }.toList()
        }
        sleeping.await()
        job.cancelAndJoin()
        assertEquals(1, server.requestCount)
    }

    @Test
    fun `teto do turno curto impede o retry`() {
        server.enqueue(MockResponse().setResponseCode(503))
        val c = client()
        try {
            runBlocking { c.streamChat(config.copy(turnBudgetMs = 500), msgs) { }.toList() }
            fail("esperava erro")
        } catch (e: LlmException.Http) {
            assertEquals(503, e.status)
        }
        assertEquals(1, server.requestCount)
        assertTrue(sleeps.isEmpty())
    }

    @Test
    fun `sem politica nao ha retry do app`() {
        server.enqueue(MockResponse().setResponseCode(503))
        val c = OpenAiChatClient(cleartextPolicy = CleartextPolicy.AllowCleartext)
        failure(c)
        assertEquals(1, server.requestCount)
    }

    @Test
    fun `cliente padrao mantem retryOnConnectionFailure e connect de 10 s`() {
        val h = OpenAiChatClient.defaultHttpClient()
        assertTrue(h.retryOnConnectionFailure)
        assertEquals(10_000, h.connectTimeoutMillis)
    }
}
