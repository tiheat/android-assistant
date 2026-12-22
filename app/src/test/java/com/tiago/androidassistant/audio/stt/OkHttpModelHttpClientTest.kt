package com.tiago.androidassistant.audio.stt

import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okio.Buffer
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Before
import org.junit.Test
import java.io.IOException

class OkHttpModelHttpClientTest {

    private lateinit var server: MockWebServer
    private val client = OkHttpModelHttpClient()

    @Before
    fun setUp() {
        server = MockWebServer()
        server.start()
    }

    @After
    fun tearDown() {
        server.shutdown()
    }

    private fun url(path: String) = "http://${server.hostName}:${server.port}$path"

    @Test
    fun `open devolve bytes binarios e content length`() {
        val payload = ByteArray(4096) { (it % 251).toByte() }
        server.enqueue(MockResponse().setResponseCode(200).setBody(Buffer().write(payload)))

        val body = client.open(url("/model.onnx"))
        val read = body.stream.use { it.readBytes() }

        assertArrayEquals(payload, read)
        assertEquals(payload.size.toLong(), body.contentLength)
    }

    @Test
    fun `http nao 2xx lanca IOException com codigo e url`() {
        server.enqueue(MockResponse().setResponseCode(404).setBody("not found"))
        val target = url("/missing.onnx")
        try {
            client.open(target).use { it.stream.readBytes() }
            fail("esperava IOException")
        } catch (e: IOException) {
            assertTrue(e.message!!.contains("HTTP 404"))
            assertTrue(e.message!!.contains(target))
        }
        // O corpo de erro é fechado; uma nova chamada continua funcionando.
        server.enqueue(MockResponse().setResponseCode(200).setBody("ok"))
        assertEquals("ok", client.open(url("/next")).stream.use { it.readBytes().decodeToString() })
    }

    @Test
    fun `segue redirect padrao como o cdn do github e huggingface`() {
        server.enqueue(
            MockResponse()
                .setResponseCode(302)
                .setHeader("Location", url("/final.bin")),
        )
        server.enqueue(MockResponse().setResponseCode(200).setBody("conteudo-final"))

        val body = client.open(url("/inicio.bin"))
        assertEquals("conteudo-final", body.stream.use { it.readBytes().decodeToString() })
    }

    @Test
    fun `falha de conexao propaga IOException`() {
        val target = url("/qualquer")
        server.shutdown()
        try {
            client.open(target)
            fail("esperava IOException")
        } catch (_: IOException) {
        }
    }
}
