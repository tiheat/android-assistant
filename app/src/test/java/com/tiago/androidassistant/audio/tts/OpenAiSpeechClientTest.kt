package com.tiago.androidassistant.audio.tts

import com.tiago.androidassistant.net.CleartextPolicy
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.SocketPolicy
import okio.Buffer
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Before
import org.junit.Test
import java.util.concurrent.TimeUnit

class OpenAiSpeechClientTest {
    private lateinit var server: MockWebServer

    @Before
    fun setUp() {
        server = MockWebServer().apply { start() }
    }

    @After
    fun tearDown() {
        server.shutdown()
    }

    private fun config(base: String = server.url("/").toString(), instructions: String = "fale com calma") =
        RemoteTtsConfig(
            baseUrl = base,
            model = "openai/gpt-4o-mini-tts",
            voice = "marin",
            instructions = instructions,
            apiKey = "sk-test",
        )

    private fun pcmResponse(bytes: ByteArray) = MockResponse()
        .setHeader("Content-Type", "audio/pcm")
        .setBody(Buffer().write(bytes))

    @Test
    fun `posts OpenAI speech request with pcm format and bearer key`() = runBlocking {
        val pcm = ByteArray(480) { it.toByte() }
        server.enqueue(pcmResponse(pcm))

        val audio = OpenAiSpeechClient(cleartextPolicy = CleartextPolicy.AllowCleartext).synthesize(config(), "Oi, tudo bem?")

        assertArrayEquals(pcm, audio)
        val request = server.takeRequest()
        assertEquals("/v1/audio/speech", request.path)
        assertEquals("POST", request.method)
        assertEquals("Bearer sk-test", request.getHeader("Authorization"))
        val body = Json.decodeFromString(JsonObject.serializer(), request.body.readUtf8())
        assertEquals("openai/gpt-4o-mini-tts", body["model"]!!.jsonPrimitive.content)
        assertEquals("Oi, tudo bem?", body["input"]!!.jsonPrimitive.content)
        assertEquals("marin", body["voice"]!!.jsonPrimitive.content)
        assertEquals("fale com calma", body["instructions"]!!.jsonPrimitive.content)
        assertEquals("pcm", body["response_format"]!!.jsonPrimitive.content)
    }

    @Test
    fun `omits blank instructions and missing key`() = runBlocking {
        server.enqueue(pcmResponse(ByteArray(4)))

        OpenAiSpeechClient(cleartextPolicy = CleartextPolicy.AllowCleartext).synthesize(config(instructions = "  ").copy(apiKey = null), "Oi")

        val request = server.takeRequest()
        assertNull(request.getHeader("Authorization"))
        val body = Json.decodeFromString(JsonObject.serializer(), request.body.readUtf8())
        assertFalse(body.containsKey("instructions"))
    }

    @Test
    fun `builds speech url without duplicating v1`() {
        assertEquals("http://h:4000/v1/audio/speech", OpenAiSpeechClient.audioSpeechUrl("http://h:4000/v1/", CleartextPolicy.AllowCleartext))
        assertNull("release só HTTPS", OpenAiSpeechClient.audioSpeechUrl("http://h:4000/v1/"))
        assertEquals("https://h/v1/audio/speech", OpenAiSpeechClient.audioSpeechUrl(" https://h "))
        assertNull(OpenAiSpeechClient.audioSpeechUrl("ftp://h"))
        assertNull(OpenAiSpeechClient.audioSpeechUrl(""))
    }

    @Test
    fun `strips wav header when proxy returns wav`() {
        val pcm = ByteArray(10) { (it + 1).toByte() }
        val wav = wav(pcm, sampleRate = 24_000)
        assertArrayEquals(pcm, OpenAiSpeechClient.decodePcm(wav))
    }

    @Test
    fun `rejects non pcm content types, wav with other sample rate and empty audio`() {
        expectProtocol { OpenAiSpeechClient.decodePcm(wav(ByteArray(4), sampleRate = 16_000)) }
        expectProtocol { OpenAiSpeechClient.decodePcm("ID3abc".toByteArray(), "audio/mpeg") }
        expectProtocol { OpenAiSpeechClient.decodePcm("OggS".toByteArray(), "audio/ogg; codecs=opus") }
        expectProtocol { OpenAiSpeechClient.decodePcm("{}".toByteArray(), "application/json; charset=utf-8") }
        expectProtocol { OpenAiSpeechClient.decodePcm("oi".toByteArray(), "text/plain") }
        expectProtocol { OpenAiSpeechClient.decodePcm(ByteArray(0), "audio/pcm") }
    }

    @Test
    fun `raw pcm is never rejected by its first bytes`() {
        val samples = listOf(
            byteArrayOf(0xFF.toByte(), 0xFF.toByte(), 1, 2),
            byteArrayOf(0xFF.toByte(), 0xE0.toByte(), 1, 2),
            byteArrayOf(0xFF.toByte(), 0xF3.toByte(), 1, 2),
            byteArrayOf(0x7B, 0x22, 1, 2),
            "ID3x".toByteArray(),
            "OggS".toByteArray(),
        )
        for (pcm in samples) {
            assertArrayEquals(pcm, OpenAiSpeechClient.decodePcm(pcm, "audio/pcm"))
            assertArrayEquals(pcm, OpenAiSpeechClient.decodePcm(pcm, null))
            assertArrayEquals(pcm, OpenAiSpeechClient.decodePcm(pcm, "application/octet-stream"))
        }
    }

    @Test
    fun `pcm starting with FF FF is accepted end to end`() = runBlocking {
        val pcm = byteArrayOf(0xFF.toByte(), 0xFF.toByte(), 0x7B, 0x00)
        server.enqueue(pcmResponse(pcm))
        assertArrayEquals(pcm, OpenAiSpeechClient(cleartextPolicy = CleartextPolicy.AllowCleartext).synthesize(config(), "Oi"))
    }

    @Test
    fun `mp3 response is rejected by content type`() = runBlocking {
        server.enqueue(MockResponse().setHeader("Content-Type", "audio/mpeg").setBody("ID3abc"))
        try {
            OpenAiSpeechClient(cleartextPolicy = CleartextPolicy.AllowCleartext).synthesize(config(), "Oi")
            fail("esperava erro de protocolo")
        } catch (e: RemoteTtsException.Protocol) {
            assertTrue(e.message!!.contains("audio/mpeg"))
        }
    }

    @Test
    fun `call timeout scales with text length within bounds`() {
        assertEquals(OpenAiSpeechClient.MIN_CALL_TIMEOUT_MS, OpenAiSpeechClient.callTimeoutFor("Oi."))
        assertEquals(OpenAiSpeechClient.MIN_CALL_TIMEOUT_MS, OpenAiSpeechClient.callTimeoutFor("a".repeat(100)))
        assertEquals(18_000L, OpenAiSpeechClient.callTimeoutFor("a".repeat(300)))
        assertEquals(OpenAiSpeechClient.MAX_CALL_TIMEOUT_MS, OpenAiSpeechClient.callTimeoutFor("a".repeat(5_000)))
        val longer = (1..600 step 50).map { OpenAiSpeechClient.callTimeoutFor("a".repeat(it)) }
        assertEquals(longer.sorted(), longer)
    }

    @Test
    fun `default http client keeps fast connect and caps the call`() {
        val client = OpenAiSpeechClient.defaultHttpClient()
        assertEquals(5_000, client.connectTimeoutMillis)
        assertEquals(OpenAiSpeechClient.MAX_CALL_TIMEOUT_MS.toInt(), client.callTimeoutMillis)
        assertEquals(OpenAiSpeechClient.MAX_CALL_TIMEOUT_MS.toInt(), client.readTimeoutMillis)
    }

    @Test
    fun `per call timeout applies on the default http client`() = runBlocking {
        server.enqueue(pcmResponse(ByteArray(4)).setHeadersDelay(3, TimeUnit.SECONDS))
        val started = System.nanoTime()
        try {
            OpenAiSpeechClient(OpenAiSpeechClient.defaultHttpClient(), CleartextPolicy.AllowCleartext, callTimeoutMs = { 300L })
                .synthesize(config(), "Oi")
            fail("esperava timeout")
        } catch (e: RemoteTtsException.Timeout) {
            val elapsedMs = (System.nanoTime() - started) / 1_000_000
            assertTrue("timeout por chamada não aplicado: $elapsedMs ms", elapsedMs < 2_000)
        }
    }

    @Test
    fun `longer text gets a longer call timeout on the wire`() = runBlocking {
        server.enqueue(pcmResponse(ByteArray(4)).setHeadersDelay(500, TimeUnit.MILLISECONDS))
        val seen = mutableListOf<String>()
        val audio = OpenAiSpeechClient(OpenAiSpeechClient.defaultHttpClient(), CleartextPolicy.AllowCleartext) { text ->
            seen += text
            if (text.length > 10) 2_000L else 100L
        }.synthesize(config(), "Uma frase bem mais longa que dez letras.")
        assertEquals(4, audio.size)
        assertEquals(1, seen.size)
    }

    @Test
    fun `drops odd trailing byte of raw pcm`() {
        assertEquals(4, OpenAiSpeechClient.decodePcm(ByteArray(5) { 1 }).size)
    }

    @Test
    fun `maps http error with body excerpt`() = runBlocking {
        server.enqueue(MockResponse().setResponseCode(400).setBody("{\"error\":{\"message\":\"Invalid voice\"}}"))
        try {
            OpenAiSpeechClient(cleartextPolicy = CleartextPolicy.AllowCleartext).synthesize(config(), "Oi")
            fail("esperava erro HTTP")
        } catch (e: RemoteTtsException.Http) {
            assertEquals(400, e.code)
            assertTrue(e.body.contains("Invalid voice"))
            assertFalse("corpo não entra na mensagem (vai para log)", e.message!!.contains("Invalid voice"))
        }
    }

    @Test
    fun `maps slow server to timeout`() = runBlocking {
        server.enqueue(pcmResponse(ByteArray(4)).setHeadersDelay(2, TimeUnit.SECONDS))
        val client = OkHttpClient.Builder().readTimeout(200, TimeUnit.MILLISECONDS).build()
        try {
            OpenAiSpeechClient(client, CleartextPolicy.AllowCleartext).synthesize(config(), "Oi")
            fail("esperava timeout")
        } catch (e: RemoteTtsException.Timeout) {
            // ok
        }
    }

    @Test
    fun `maps refused connection to network error`() = runBlocking {
        val base = server.url("/").toString()
        server.shutdown()
        try {
            OpenAiSpeechClient(cleartextPolicy = CleartextPolicy.AllowCleartext).synthesize(config(base = base), "Oi")
            fail("esperava erro de rede")
        } catch (e: RemoteTtsException.Network) {
            // ok
        }
    }

    @Test
    fun `cancelling the coroutine cancels the http call quickly`() = runBlocking {
        server.enqueue(MockResponse().setSocketPolicy(SocketPolicy.NO_RESPONSE))
        val started = System.nanoTime()
        val call = async(Dispatchers.IO) { runCatching { OpenAiSpeechClient(cleartextPolicy = CleartextPolicy.AllowCleartext).synthesize(config(), "Oi") } }
        withContext(Dispatchers.IO) { server.takeRequest(5, TimeUnit.SECONDS) }
        delay(50)
        call.cancel()
        call.join()
        val elapsedMs = (System.nanoTime() - started) / 1_000_000
        assertTrue("cancelamento demorou $elapsedMs ms", elapsedMs < 3_000)
        assertTrue(call.isCancelled)
    }

    @Test
    fun `release policy refuses http before network`() = runBlocking {
        try {
            OpenAiSpeechClient().synthesize(config(), "Oi")
            fail("esperava recusa de http://")
        } catch (e: RemoteTtsException.Protocol) {
            assertEquals(CleartextPolicy.CLEARTEXT_NOT_ALLOWED_MESSAGE, e.message)
        }
        assertEquals(0, server.requestCount)
    }

    @Test
    fun `invalid config fails before network`() = runBlocking {
        expectProtocolSuspend { OpenAiSpeechClient(cleartextPolicy = CleartextPolicy.AllowCleartext).synthesize(config(base = "nope"), "Oi") }
        expectProtocolSuspend { OpenAiSpeechClient(cleartextPolicy = CleartextPolicy.AllowCleartext).synthesize(config().copy(voice = " "), "Oi") }
        assertEquals(0, server.requestCount)
    }

    private fun expectProtocol(block: () -> Unit) {
        try {
            block()
            fail("esperava erro de protocolo")
        } catch (e: RemoteTtsException.Protocol) {
            // ok
        }
    }

    private suspend fun expectProtocolSuspend(block: suspend () -> Unit) {
        try {
            block()
            fail("esperava erro de protocolo")
        } catch (e: RemoteTtsException.Protocol) {
            // ok
        }
    }

    private fun wav(pcm: ByteArray, sampleRate: Int): ByteArray {
        val buf = Buffer()
        buf.writeUtf8("RIFF").writeIntLe(36 + pcm.size).writeUtf8("WAVE")
        buf.writeUtf8("fmt ").writeIntLe(16).writeShortLe(1).writeShortLe(1)
            .writeIntLe(sampleRate).writeIntLe(sampleRate * 2).writeShortLe(2).writeShortLe(16)
        buf.writeUtf8("data").writeIntLe(pcm.size).write(pcm)
        return buf.readByteArray()
    }

    @Test
    fun `default client does not follow redirects that change protocol`() {
        assertFalse(OpenAiSpeechClient.defaultHttpClient().followSslRedirects)
    }

    @Test
    fun `redirect to another protocol is blocked and falls back as http error`() = runBlocking {
        server.enqueue(
            MockResponse()
                .setResponseCode(302)
                .setHeader("Location", "https://${server.hostName}:${server.port}/v1/audio/speech"),
        )
        try {
            OpenAiSpeechClient(OpenAiSpeechClient.defaultHttpClient(), CleartextPolicy.AllowCleartext)
                .synthesize(config(), "Oi")
            fail("esperava erro HTTP")
        } catch (e: RemoteTtsException.Http) {
            assertEquals(302, e.code)
        }
        assertEquals("só o pedido original, sem seguir o redirect", 1, server.requestCount)
    }

    @Test
    fun `same protocol redirect is still followed`() = runBlocking {
        server.enqueue(MockResponse().setResponseCode(307).setHeader("Location", server.url("/v1/audio/speech2").toString()))
        server.enqueue(pcmResponse(ByteArray(4)))
        val audio = OpenAiSpeechClient(OpenAiSpeechClient.defaultHttpClient(), CleartextPolicy.AllowCleartext)
            .synthesize(config(), "Oi")
        assertEquals(4, audio.size)
        assertEquals(2, server.requestCount)
    }
}
