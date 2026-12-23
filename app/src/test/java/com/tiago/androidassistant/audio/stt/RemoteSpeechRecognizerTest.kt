package com.tiago.androidassistant.audio.stt

import com.tiago.androidassistant.llm.LlmException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.nio.ByteBuffer
import java.nio.ByteOrder

@OptIn(ExperimentalCoroutinesApi::class)
class RemoteSpeechRecognizerTest {

    private class FakeRecognizer(var result: String = "local") : SpeechRecognizer {
        var calls = 0
        var closed = false
        var failure: Exception? = null
        var gate: CompletableDeferred<Unit>? = null

        override suspend fun transcribe(samples: FloatArray, sampleRate: Int): String {
            calls++
            gate?.await()
            failure?.let { throw it }
            return result
        }

        override fun close() {
            closed = true
        }
    }

    @Test
    fun `envia WAV PCM16 da fala e limpa o texto do servidor`() = runTest {
        var sent: ByteArray? = null
        var sentConfig: TranscriptionConfig? = null
        val config = TranscriptionConfig(baseUrl = "http://h", model = "m", apiKey = "k")
        val remote = RemoteSpeechRecognizer({ c, wav -> sentConfig = c; sent = wav; " [música] Liga a luz . " }, config)

        val text = remote.transcribe(floatArrayOf(0f, 0.5f, -1f, 2f), 16_000)

        assertEquals("Liga a luz.", text)
        assertEquals(config, sentConfig)
        val wav = ByteBuffer.wrap(sent!!).order(ByteOrder.LITTLE_ENDIAN)
        assertEquals(44 + 8, sent!!.size)
        assertEquals(16_000, wav.getInt(24))
        assertEquals(1.toShort(), wav.getShort(22)) // mono
        assertEquals(16.toShort(), wav.getShort(34))
        assertEquals(listOf<Short>(0, 16383, -32767, 32767), (0 until 4).map { wav.getShort(44 + it * 2) })
    }

    @Test
    fun `audio vazio nao chama o servidor`() = runTest {
        var calls = 0
        val remote = RemoteSpeechRecognizer({ _, _ -> calls++; "x" }, TranscriptionConfig("http://h", "m"))
        assertEquals("", remote.transcribe(FloatArray(0), 16_000))
        assertEquals(0, calls)
    }

    @Test
    fun `remoto ok nao carrega o aparelho`() = runTest {
        val primary = FakeRecognizer("remoto")
        var loads = 0
        val stt = FallbackSpeechRecognizer(primary, { loads++; FakeRecognizer() })

        assertEquals("remoto", stt.transcribe(FloatArray(10), 16_000))
        assertEquals(0, loads)
        assertNull(stt.notice)
    }

    @Test
    fun `texto vazio do remoto vale como sem fala`() = runTest {
        var loads = 0
        val stt = FallbackSpeechRecognizer(FakeRecognizer(""), { loads++; FakeRecognizer() })
        assertEquals("", stt.transcribe(FloatArray(10), 16_000))
        assertEquals(0, loads)
    }

    @Test
    fun `falha do remoto usa o aparelho uma vez e avisa`() = runTest {
        val primary = FakeRecognizer().apply { failure = LlmException.Http(500, "boom") }
        val local = FakeRecognizer("do aparelho")
        var loads = 0
        val logs = mutableListOf<String>()
        val stt = FallbackSpeechRecognizer(primary, { loads++; local }, log = { m, _ -> logs += m })

        assertEquals("do aparelho", stt.transcribe(FloatArray(10), 16_000))
        assertEquals("Servidor de transcrição indisponível; usei a do aparelho.", stt.notice)
        assertEquals(1, logs.size)
        assertEquals("do aparelho", stt.transcribe(FloatArray(10), 16_000))
        assertEquals(1, loads) // reaproveitado

        primary.failure = null
        primary.result = "remoto"
        assertEquals("remoto", stt.transcribe(FloatArray(10), 16_000))
        assertNull(stt.notice) // aviso é da última transcrição

        stt.close()
        assertTrue(primary.closed)
        assertTrue(local.closed)
    }

    @Test
    fun `cancelamento nao cai no aparelho`() = runTest {
        val primary = FakeRecognizer().apply { gate = CompletableDeferred() }
        var loads = 0
        val stt = FallbackSpeechRecognizer(primary, { loads++; FakeRecognizer() })
        var cancelled = false
        val job = launch {
            try {
                stt.transcribe(FloatArray(10), 16_000)
            } catch (e: CancellationException) {
                cancelled = true
                throw e
            }
        }
        runCurrent()
        job.cancel()
        runCurrent()
        assertTrue(cancelled)
        assertEquals(0, loads)
    }

    @Test
    fun `falha ao carregar o aparelho propaga o erro`() = runTest {
        val primary = FakeRecognizer().apply { failure = LlmException.Timeout() }
        val stt = FallbackSpeechRecognizer(primary, { throw IllegalStateException("sem modelo") })
        val error = runCatching { stt.transcribe(FloatArray(10), 16_000) }.exceptionOrNull()
        assertEquals("sem modelo", error?.message)
        assertNull(stt.notice)
    }

    @Test
    fun `close sem reserva carregada so fecha o remoto`() {
        val primary = FakeRecognizer()
        val stt = FallbackSpeechRecognizer(primary, { FakeRecognizer() })
        stt.close()
        assertTrue(primary.closed)
        assertFalse(primary.calls > 0)
    }

    @Test
    fun `encodeWav16 escreve cabecalho RIFF valido`() {
        val bytes = encodeWav16(floatArrayOf(0.5f, -0.5f), 16_000)
        val b = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)
        assertArrayEquals("RIFF".toByteArray(), bytes.copyOfRange(0, 4))
        assertEquals(36 + 4, b.getInt(4))
        assertArrayEquals("WAVE".toByteArray(), bytes.copyOfRange(8, 12))
        assertArrayEquals("data".toByteArray(), bytes.copyOfRange(36, 40))
        assertEquals(4, b.getInt(40))
        assertEquals(32_000, b.getInt(28)) // byte rate
    }

    @Test
    fun `aviso de reserva nao expoe host nem mensagem tecnica`() = runTest {
        val primary = FakeRecognizer().apply {
            failure = LlmException.Network(java.net.UnknownHostException("litellm.casa.example: 192.168.0.10"))
        }
        val logged = mutableListOf<Throwable?>()
        val stt = FallbackSpeechRecognizer(primary, { FakeRecognizer() }, log = { _, e -> logged += e })
        stt.transcribe(FloatArray(10), 16_000)
        val notice = stt.notice!!
        assertEquals(FallbackSpeechRecognizer.FALLBACK_NOTICE, notice)
        assertFalse(notice.contains("192.168") || notice.contains("litellm") || notice.contains("Falha de rede"))
        assertTrue("detalhe só no log", logged.single() is LlmException.Network)
    }

    @Test
    fun `rede ou timeout pausam o remoto e os proximos comandos vao direto ao aparelho`() = runTest {
        var now = 0L
        val cooldown = RemoteSttCooldown(durationMs = 60_000, nowMs = { now })
        val primary = FakeRecognizer("remoto").apply { failure = LlmException.Timeout() }
        val local = FakeRecognizer("local")
        var loads = 0
        val stt = FallbackSpeechRecognizer(primary, { loads++; local }, cooldown)

        assertEquals("local", stt.transcribe(FloatArray(10), 16_000))
        assertEquals(1, primary.calls)
        assertTrue(cooldown.isActive)

        // Durante a pausa o servidor nem é tentado, mesmo que já tenha voltado.
        primary.failure = null
        now = 59_999
        assertEquals("local", stt.transcribe(FloatArray(10), 16_000))
        assertEquals(1, primary.calls)
        assertEquals(FallbackSpeechRecognizer.FALLBACK_NOTICE, stt.notice)
        assertEquals(1, loads)

        // Passada a pausa, volta ao remoto e o sucesso zera a pausa.
        now = 60_000
        assertEquals("remoto", stt.transcribe(FloatArray(10), 16_000))
        assertEquals(2, primary.calls)
        assertFalse(cooldown.isActive)
        assertNull(stt.notice)
    }

    @Test
    fun `erro de configuracao cai no aparelho mas nao pausa o remoto`() = runTest {
        val cooldown = RemoteSttCooldown(nowMs = { 0L })
        for (error in listOf(LlmException.Http(401, "x"), LlmException.Http(400, "x"), LlmException.Protocol("x"))) {
            val stt = FallbackSpeechRecognizer(FakeRecognizer().apply { failure = error }, { FakeRecognizer() }, cooldown)
            assertEquals("local", stt.transcribe(FloatArray(10), 16_000))
            assertFalse(cooldown.isActive)
        }
        for (status in listOf(502, 503, 504)) {
            assertTrue(RemoteSttCooldown.isOutage(LlmException.Http(status, "")))
        }
        assertTrue(RemoteSttCooldown.isOutage(LlmException.Network(java.io.IOException("x"))))
    }

    @Test
    fun `pausa ativa usa o Whisper pre-carregado e o fecha no close`() = runTest {
        val cooldown = RemoteSttCooldown(nowMs = { 0L }).apply { trip() }
        val primary = FakeRecognizer("remoto")
        val preloaded = FakeRecognizer("pre")
        var loads = 0
        val stt = FallbackSpeechRecognizer(primary, { loads++; FakeRecognizer() }, cooldown, preloaded = preloaded)
        assertEquals("pre", stt.transcribe(FloatArray(10), 16_000))
        assertEquals(0, primary.calls)
        assertEquals(0, loads)
        stt.close()
        assertTrue(preloaded.closed)
    }

    @Test
    fun `cancelar durante a reserva propaga e nao deixa aviso`() = runTest {
        val primary = FakeRecognizer().apply { failure = LlmException.Timeout() }
        val local = FakeRecognizer("local").apply { gate = CompletableDeferred() }
        val stt = FallbackSpeechRecognizer(primary, { local })
        val job = launch { stt.transcribe(FloatArray(10), 16_000) }
        runCurrent()
        assertEquals(1, local.calls)
        job.cancel()
        runCurrent()
        assertTrue(job.isCancelled)
        assertNull(stt.notice)
        stt.close()
        assertTrue(local.closed)
    }
}
