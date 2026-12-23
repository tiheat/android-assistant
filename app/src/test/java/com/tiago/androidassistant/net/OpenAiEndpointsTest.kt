package com.tiago.androidassistant.net

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class OpenAiEndpointsTest {

    @Test
    fun `endpoints usam https em release e rejeitam http`() {
        val base = "https://llm.example/proxy"
        assertEquals(
            "https://llm.example/proxy/v1/chat/completions",
            OpenAiEndpoints.chatCompletions(base, CleartextPolicy.HttpsOnly),
        )
        assertEquals(
            "https://llm.example/proxy/v1/audio/speech",
            OpenAiEndpoints.audioSpeech(base, CleartextPolicy.HttpsOnly),
        )
        assertEquals(
            "https://llm.example/proxy/v1/audio/transcriptions",
            OpenAiEndpoints.audioTranscriptions(base, CleartextPolicy.HttpsOnly),
        )

        val httpBase = "http://127.0.0.1:4000"
        assertNull(OpenAiEndpoints.chatCompletions(httpBase, CleartextPolicy.HttpsOnly))
        assertNull(OpenAiEndpoints.audioSpeech(httpBase, CleartextPolicy.HttpsOnly))
        assertNull(OpenAiEndpoints.audioTranscriptions(httpBase, CleartextPolicy.HttpsOnly))
    }

    @Test
    fun `debug aceita http nos endpoints OpenAI`() {
        val base = "http://127.0.0.1:4000/v1/"
        assertEquals(
            "http://127.0.0.1:4000/v1/chat/completions",
            OpenAiEndpoints.chatCompletions(base, CleartextPolicy.AllowCleartext),
        )
        assertEquals(
            "http://127.0.0.1:4000/v1/audio/speech",
            OpenAiEndpoints.audioSpeech(base, CleartextPolicy.AllowCleartext),
        )
        assertEquals(
            "http://127.0.0.1:4000/v1/audio/transcriptions",
            OpenAiEndpoints.audioTranscriptions(base, CleartextPolicy.AllowCleartext),
        )
    }

    @Test
    fun `normaliza barra final sufixo v1 e rejeita url invalida`() {
        assertEquals(
            "https://example.com/v1/chat/completions",
            OpenAiEndpoints.chatCompletions("  https://example.com/  "),
        )
        assertEquals(
            "https://example.com/v1/audio/speech",
            OpenAiEndpoints.audioSpeech("https://example.com/v1"),
        )
        assertNull(OpenAiEndpoints.chatCompletions(""))
        assertNull(OpenAiEndpoints.chatCompletions("nao-e-url"))
        assertNull(OpenAiEndpoints.audioTranscriptions("ftp://example.com"))
        assertNotNull(
            OpenAiEndpoints.audioTranscriptions("https://example.com"),
        )
    }

    @Test
    fun `rejeita query e fragment na base url`() {
        assertNull(OpenAiEndpoints.chatCompletions("https://example.com?x=1"))
        assertNull(OpenAiEndpoints.chatCompletions("https://example.com/#frag"))
        assertNull(OpenAiEndpoints.audioSpeech("https://example.com/v1?x=1"))
        assertNull(OpenAiEndpoints.audioTranscriptions("https://example.com/v1#frag"))
        assertNull(
            OpenAiEndpoints.audioSpeech(
                "http://127.0.0.1:4000?x=1",
                CleartextPolicy.AllowCleartext,
            ),
        )
    }

    @Test
    fun `politica de cleartext e explicita`() {
        assertFalse(CleartextPolicy.HttpsOnly.allowCleartext)
        assertTrue(CleartextPolicy.AllowCleartext.allowCleartext)
    }
}
