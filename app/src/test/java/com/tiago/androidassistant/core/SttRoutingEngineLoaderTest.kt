package com.tiago.androidassistant.core

import com.tiago.androidassistant.audio.stt.FallbackSpeechRecognizer
import com.tiago.androidassistant.audio.stt.RemoteSttCooldown
import com.tiago.androidassistant.audio.stt.SpeechRecognizer
import com.tiago.androidassistant.audio.stt.TranscriptionConfig
import com.tiago.androidassistant.audio.vad.VoiceActivityDetector
import com.tiago.androidassistant.audio.wake.WakeWordDetector
import com.tiago.androidassistant.data.AppSettings
import com.tiago.androidassistant.data.SttMode
import com.tiago.androidassistant.llm.LlmException
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

class SttRoutingEngineLoaderTest {

    private class LocalRecognizer : SpeechRecognizer {
        override suspend fun transcribe(samples: FloatArray, sampleRate: Int) = "local"
        override fun close() = Unit
    }

    private class Delegate : VoiceEngineLoader {
        val local = LocalRecognizer()
        var recognizerLoads = 0
        var ensured = 0
        var lastMode: ModelDownloadMode? = null
        override suspend fun ensureModels(onProgress: (Float?) -> Unit, downloadMode: ModelDownloadMode) {
            ensured++
            lastMode = downloadMode
        }
        override fun requiresDownload(): Boolean = false
        override suspend fun loadWake(): WakeWordDetector = error("não usado")
        override suspend fun loadVad(): VoiceActivityDetector = error("não usado")
        override suspend fun loadRecognizer(): SpeechRecognizer {
            recognizerLoads++
            return local
        }
    }

    private val llm = AppSettings(baseUrl = "https://litellm.local", model = "chat", apiKey = "sk-x")

    @Test
    fun `no aparelho usa o Whisper do delegate`() = runTest {
        val delegate = Delegate()
        val loader = SttRoutingEngineLoader(delegate, { llm.copy(sttMode = SttMode.ON_DEVICE) }, { _, _ -> error("não deve chamar") })
        assertSame(delegate.local, loader.loadRecognizer())
        loader.ensureModels({}, ModelDownloadMode.UNMETERED_ONLY)
        assertEquals(1, delegate.ensured) // o resto é delegado, inclusive o modo de download
        assertEquals(ModelDownloadMode.UNMETERED_ONLY, delegate.lastMode)
    }

    @Test
    fun `LiteLLM manda URL, chave e modelo de audio e so carrega o aparelho se falhar`() = runTest {
        val delegate = Delegate()
        var sent: TranscriptionConfig? = null
        var fail = false
        val loader = SttRoutingEngineLoader(
            delegate,
            { llm.copy(sttMode = SttMode.LITELLM, sttModel = "openai/gpt-transcribe") },
            { config, _ ->
                sent = config
                if (fail) throw LlmException.Http(503, "x")
                "remoto"
            },
        )
        val recognizer = loader.loadRecognizer()
        assertTrue(recognizer is FallbackSpeechRecognizer)
        assertEquals(0, delegate.recognizerLoads)
        assertEquals("remoto", recognizer.transcribe(FloatArray(4), 16_000))
        assertEquals(TranscriptionConfig("https://litellm.local", "openai/gpt-transcribe", "sk-x", "pt"), sent)

        fail = true
        assertEquals("local", recognizer.transcribe(FloatArray(4), 16_000))
        assertEquals(1, delegate.recognizerLoads)
    }

    @Test
    fun `reconhecedor local da confirmacao e sempre o do aparelho, mesmo com o LiteLLM`() = runTest {
        val delegate = Delegate()
        val loader = SttRoutingEngineLoader(
            delegate,
            { llm.copy(sttMode = SttMode.LITELLM, sttModel = "openai/gpt-transcribe") },
            { _, _ -> error("a confirmação não vai ao servidor") },
        )
        assertSame(delegate.local, loader.loadLocalRecognizer())
        assertEquals(1, delegate.recognizerLoads)
    }

    @Test
    fun `LiteLLM sem URL valida cai no aparelho`() = runTest {
        val delegate = Delegate()
        val logs = mutableListOf<String>()
        val loader = SttRoutingEngineLoader(
            delegate,
            { AppSettings(baseUrl = "", sttMode = SttMode.LITELLM) },
            { _, _ -> error("não deve chamar") },
            log = { m, _ -> logs += m },
        )
        assertSame(delegate.local, loader.loadRecognizer())
        assertTrue(logs.single().contains("aparelho"))
    }

    @Test
    fun `relê o modo a cada comando`() = runTest {
        val delegate = Delegate()
        var settings = llm.copy(sttMode = SttMode.ON_DEVICE)
        val loader = SttRoutingEngineLoader(delegate, { settings }, { _, _ -> "remoto" })
        assertSame(delegate.local, loader.loadRecognizer())
        settings = settings.copy(sttMode = SttMode.LITELLM)
        assertEquals("remoto", loader.loadRecognizer().transcribe(FloatArray(4), 16_000))
    }

    @Test
    fun `servidor fora pausa o remoto e o proximo comando ja pre-carrega o Whisper`() = runTest {
        val delegate = Delegate()
        var now = 0L
        var remoteCalls = 0
        val loader = SttRoutingEngineLoader(
            delegate,
            { llm.copy(sttMode = SttMode.LITELLM) },
            { _, _ ->
                remoteCalls++
                throw LlmException.Network(java.io.IOException("down"))
            },
            cooldown = RemoteSttCooldown(durationMs = 60_000, nowMs = { now }),
        )
        assertEquals("local", loader.loadRecognizer().transcribe(FloatArray(4), 16_000))
        assertEquals(1, remoteCalls)
        assertEquals(1, delegate.recognizerLoads)

        now = 30_000
        val next = loader.loadRecognizer()
        assertEquals(2, delegate.recognizerLoads) // carregado já no loadRecognizer (junto da captura)
        assertEquals("local", next.transcribe(FloatArray(4), 16_000))
        assertEquals(1, remoteCalls)
        assertEquals(FallbackSpeechRecognizer.FALLBACK_NOTICE, next.notice)
    }
}
