package com.tiago.androidassistant.audio.stt

import com.tiago.androidassistant.llm.LlmException
import com.tiago.androidassistant.net.CleartextPolicy
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.Call
import okhttp3.EventListener
import java.util.concurrent.CountDownLatch
import kotlinx.coroutines.async
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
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

class OpenAiTranscriptionClientTest {

    private lateinit var server: MockWebServer
    // MockWebServer é http: os testes usam a política do build debug.
    private val client = OpenAiTranscriptionClient(cleartextPolicy = CleartextPolicy.AllowCleartext)

    @Before
    fun setUp() {
        server = MockWebServer()
        server.start()
    }

    @After
    fun tearDown() {
        server.shutdown()
    }

    private fun config(model: String = "openai/gpt-transcribe", apiKey: String? = "sk-test", suffix: String = "") =
        TranscriptionConfig(baseUrl = "http://${server.hostName}:${server.port}$suffix", model = model, apiKey = apiKey)

    private val wav = encodeWav16(FloatArray(1600) { 0.25f })

    private fun json(body: String, code: Int = 200) =
        MockResponse().setResponseCode(code).setHeader("Content-Type", "application/json").setBody(body)

    @Test
    fun `envia multipart com arquivo WAV, modelo, idioma pt e json, com Bearer`() = runBlocking {
        server.enqueue(json("""{"text":" Qual é a previsão do tempo? ","usage":{"seconds":4.0}}"""))

        val text = client.transcribe(config(), wav)

        assertEquals("Qual é a previsão do tempo?", text)
        val request = server.takeRequest(1, TimeUnit.SECONDS)!!
        assertEquals("POST", request.method)
        assertEquals("/v1/audio/transcriptions", request.path)
        assertEquals("Bearer sk-test", request.getHeader("Authorization"))
        assertTrue(request.getHeader("Content-Type")!!.startsWith("multipart/form-data; boundary="))
        val body = request.body.readByteArray()
        val textBody = String(body, Charsets.ISO_8859_1)
        assertTrue(textBody.contains("""name="file"; filename="audio.wav""""))
        assertTrue(textBody.contains("Content-Type: audio/wav"))
        assertTrue(textBody.contains("name=\"model\"\r\nContent-Length: 21\r\n\r\nopenai/gpt-transcribe"))
        assertTrue(textBody.contains("name=\"language\"\r\nContent-Length: 2\r\n\r\npt"))
        assertTrue(textBody.contains("name=\"response_format\"\r\nContent-Length: 4\r\n\r\njson"))
        // O WAV vai inteiro, byte a byte.
        val start = textBody.indexOf("RIFF")
        assertTrue(start >= 0)
        assertEquals(wav.toList(), body.copyOfRange(start, start + wav.size).toList())
    }

    @Test
    fun `base com v1 e barra final nao duplica o segmento`() = runBlocking {
        server.enqueue(json("""{"text":"ok"}"""))
        client.transcribe(config(suffix = "/v1/"), wav)
        assertEquals("/v1/audio/transcriptions", server.takeRequest().path)
    }

    @Test
    fun `sem chave nao manda Authorization`() = runBlocking {
        server.enqueue(json("""{"text":"ok"}"""))
        client.transcribe(config(apiKey = "  "), wav)
        assertNull(server.takeRequest().getHeader("Authorization"))
    }

    @Test
    fun `texto vazio do servidor e resposta valida`() = runBlocking {
        server.enqueue(json("""{"text":"","usage":{"type":"duration","seconds":1.0},"languages":[]}"""))
        assertEquals("", client.transcribe(config(), wav))
    }

    @Test
    fun `aceita resposta em texto puro`() = runBlocking {
        server.enqueue(MockResponse().setHeader("Content-Type", "text/plain").setBody("Liga a luz da sala.\n"))
        assertEquals("Liga a luz da sala.", client.transcribe(config(), wav))
    }

    @Test
    fun `erro HTTP do LiteLLM vira Http com a mensagem resumida`() = runBlocking {
        server.enqueue(
            json(
                """{"error":{"message":"litellm.BadRequestError: anthropic/x does not support audio transcription.\n\nLiteLLM: model group...","type":null,"code":"400"}}""",
                code = 400,
            ),
        )
        try {
            client.transcribe(config(model = "anthropic/x"), wav)
            fail("esperava LlmException.Http")
        } catch (e: LlmException.Http) {
            assertEquals(400, e.status)
            assertEquals("litellm.BadRequestError: anthropic/x does not support audio transcription.", e.body)
        }
    }

    @Test
    fun `401 com corpo nao JSON mantem o texto`() = runBlocking {
        server.enqueue(MockResponse().setResponseCode(401).setBody("unauthorized"))
        try {
            client.transcribe(config(), wav)
            fail("esperava LlmException.Http")
        } catch (e: LlmException.Http) {
            assertEquals(401, e.status)
            assertEquals("unauthorized", e.body)
        }
    }

    @Test
    fun `JSON sem text e erro de protocolo`() = runBlocking {
        server.enqueue(json("""{"foo":"bar"}"""))
        try {
            client.transcribe(config(), wav)
            fail("esperava LlmException.Protocol")
        } catch (e: LlmException.Protocol) {
            assertTrue(e.message!!.contains("text"))
        }
    }

    @Test
    fun `URL invalida e modelo vazio falham antes da rede`() = runBlocking {
        try {
            client.transcribe(TranscriptionConfig(baseUrl = "ftp://x", model = "m"), wav)
            fail("esperava Protocol")
        } catch (e: LlmException.Protocol) {
            assertTrue(e.message!!.contains("URL"))
        }
        try {
            client.transcribe(config(model = " "), wav)
            fail("esperava Protocol")
        } catch (e: LlmException.Protocol) {
            assertTrue(e.message!!.contains("Modelo"))
        }
        assertEquals(0, server.requestCount)
    }

    @Test
    fun `release (so HTTPS) rejeita http antes de qualquer requisicao`() = runBlocking {
        try {
            OpenAiTranscriptionClient().transcribe(config(), wav)
            fail("esperava Protocol")
        } catch (e: LlmException.Protocol) {
            assertEquals(CleartextPolicy.CLEARTEXT_NOT_ALLOWED_MESSAGE, e.message)
        }
        assertEquals(0, server.requestCount)
    }

    @Test
    fun `servidor que nao responde vira Timeout`() = runBlocking {
        server.enqueue(MockResponse().setSocketPolicy(SocketPolicy.NO_RESPONSE))
        val fast = OpenAiTranscriptionClient(
            OkHttpClient.Builder().readTimeout(300, TimeUnit.MILLISECONDS).build(),
            CleartextPolicy.AllowCleartext,
        )
        try {
            fast.transcribe(config(), wav)
            fail("esperava Timeout")
        } catch (e: LlmException.Timeout) {
            // ok
        }
    }

    @Test
    fun `conexao recusada vira Network`() = runBlocking {
        val port = server.port
        server.shutdown()
        try {
            client.transcribe(TranscriptionConfig(baseUrl = "http://127.0.0.1:$port", model = "m"), wav)
            fail("esperava Network")
        } catch (e: LlmException.Network) {
            // ok
        }
    }

    @Test
    fun `cancelar a coroutine cancela a chamada HTTP`() = runBlocking {
        server.enqueue(MockResponse().setSocketPolicy(SocketPolicy.NO_RESPONSE))
        val canceled = CountDownLatch(1)
        val http = OkHttpClient.Builder()
            .eventListener(object : EventListener() {
                override fun canceled(call: Call) = canceled.countDown()
            })
            .build()
        val job = async(Dispatchers.IO) { OpenAiTranscriptionClient(http, CleartextPolicy.AllowCleartext).transcribe(config(), wav) }
        withContext(Dispatchers.IO) { server.takeRequest(2, TimeUnit.SECONDS) }!! // chegou e está pendurada
        job.cancel()
        try {
            withTimeout(2_000) { job.await() }
            fail("esperava cancelamento")
        } catch (e: CancellationException) {
            assertTrue(job.isCancelled)
        }
        assertTrue("Call.cancel() chamado", canceled.await(2, TimeUnit.SECONDS))
    }

    @Test
    fun `parse e resumo de erro`() {
        assertEquals("oi", OpenAiTranscriptionClient.parseTranscription("""{"text":"oi"}"""))
        assertEquals("", OpenAiTranscriptionClient.parseTranscription("""{"text":null}"""))
        assertEquals("oi", OpenAiTranscriptionClient.parseTranscription("oi\n"))
        assertEquals("boom", OpenAiTranscriptionClient.errorSummary("""{"error":"boom"}"""))
        assertEquals("x".repeat(200), OpenAiTranscriptionClient.errorSummary("x".repeat(500)))
    }

    @Test
    fun `cliente padrao tem timeouts curtos para cair logo na reserva`() {
        val http = OpenAiTranscriptionClient.defaultHttpClient()
        assertEquals(5_000, http.connectTimeoutMillis)
        assertEquals(10_000, http.readTimeoutMillis)
        assertEquals(10_000, http.writeTimeoutMillis)
        assertEquals(12_000, http.callTimeoutMillis)
    }

    @Test
    fun `cliente padrao nao segue redirecionamentos`() {
        val http = OpenAiTranscriptionClient.defaultHttpClient()
        assertFalse(http.followRedirects)
        assertFalse(http.followSslRedirects)
    }

    @Test
    fun `307 para http nao reenvia o audio nem a chave e vira erro de protocolo`() = runBlocking {
        val other = MockWebServer().apply { start() }
        try {
            for (code in listOf(307, 308)) {
                server.enqueue(
                    MockResponse().setResponseCode(code)
                        .setHeader("Location", "http://${other.hostName}:${other.port}/v1/audio/transcriptions"),
                )
                // Debug (aceita http://) usando o cliente padrão do app: mesmo assim não segue.
                val debugClient = OpenAiTranscriptionClient(
                    OpenAiTranscriptionClient.defaultHttpClient(),
                    CleartextPolicy.AllowCleartext,
                )
                try {
                    debugClient.transcribe(config(), wav)
                    fail("esperava Protocol para $code")
                } catch (e: LlmException.Protocol) {
                    assertTrue(e.message!!.contains("HTTP $code"))
                    assertFalse("sem host na mensagem", e.message!!.contains(other.hostName + ":"))
                }
            }
            assertEquals(2, server.requestCount)
            assertEquals("nenhuma segunda requisição para o destino do redirect", 0, other.requestCount)
        } finally {
            other.shutdown()
        }
    }

    @Test
    fun `redirecionamento cai na transcricao do aparelho sem pausar o remoto`() {
        val error = LlmException.Protocol("redirect")
        assertFalse(RemoteSttCooldown.isOutage(error))
    }
}
