package com.tiago.androidassistant.audio.tts

import com.tiago.androidassistant.R
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class RemoteTtsErrorsTest {
    private val rawBody = "{\"error\":{\"message\":\"litellm.BadRequestError: OpenAIException - Invalid value\"}}"

    @Test
    fun `http errors never carry the raw body`() {
        for (code in listOf(400, 401, 403, 404, 408, 422, 429, 500, 503, 504, 418)) {
            val message = remoteTtsUserMessage(RemoteTtsException.Http(code, rawBody))
            assertFalse(message.args.toString(), message.args.any { it.toString().contains("litellm") })
        }
    }

    @Test
    fun `maps each failure to its string resource`() {
        fun http(code: Int) = remoteTtsUserMessage(RemoteTtsException.Http(code, rawBody))
        assertEquals(RemoteTtsUserMessage(R.string.tts_error_http_bad_request, listOf(400)), http(400))
        assertEquals(RemoteTtsUserMessage(R.string.tts_error_http_auth, listOf(401)), http(401))
        assertEquals(RemoteTtsUserMessage(R.string.tts_error_http_auth, listOf(403)), http(403))
        assertEquals(RemoteTtsUserMessage(R.string.tts_error_http_not_found), http(404))
        assertEquals(RemoteTtsUserMessage(R.string.tts_error_http_slow, listOf(504)), http(504))
        assertEquals(RemoteTtsUserMessage(R.string.tts_error_http_rate_limit), http(429))
        assertEquals(RemoteTtsUserMessage(R.string.tts_error_http_server, listOf(503)), http(503))
        assertEquals(RemoteTtsUserMessage(R.string.tts_error_http_other, listOf(418)), http(418))
        assertEquals(
            RemoteTtsUserMessage(R.string.tts_error_network),
            remoteTtsUserMessage(RemoteTtsException.Network(RuntimeException("UnknownHost"))),
        )
        assertEquals(RemoteTtsUserMessage(R.string.tts_error_timeout), remoteTtsUserMessage(RemoteTtsException.Timeout()))
        assertEquals(
            RemoteTtsUserMessage(R.string.tts_error_protocol, listOf("Voz não configurada")),
            remoteTtsUserMessage(RemoteTtsException.Protocol("Voz não configurada")),
        )
        assertEquals(RemoteTtsUserMessage(R.string.tts_error_playback), remoteTtsUserMessage(IllegalStateException("boom")))
    }

    @Test
    fun `strings are portuguese and take the expected arguments`() {
        val xml = File("src/main/res/values/strings.xml").readText()
        fun text(name: String) = Regex("<string name=\"$name\">([^<]*)</string>").find(xml)!!.groupValues[1]
        for (name in listOf("tts_error_http_bad_request", "tts_error_http_auth", "tts_error_http_slow", "tts_error_http_server", "tts_error_http_other")) {
            assertEquals(name, true, text(name).contains("%1\$d"))
        }
        assertEquals(true, text("tts_error_network").startsWith("Sem conexão"))
        assertEquals(true, text("tts_error_http_auth").contains("chave"))
    }

    @Test
    fun `http exception message and log line never carry the body outside debug`() {
        val e = RemoteTtsException.Http(400, rawBody)
        assertEquals("TTS remoto respondeu HTTP 400", e.message)
        assertEquals("TTS remoto falhou", remoteTtsLogMessage("TTS remoto falhou", e, includeBody = false))
        assertTrue(remoteTtsLogMessage("TTS remoto falhou", e, includeBody = true).contains("Invalid value"))
        assertEquals("x", remoteTtsLogMessage("x", RemoteTtsException.Timeout(), includeBody = true))
    }
}
