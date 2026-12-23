package com.tiago.androidassistant.audio.stt

import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder

/**
 * Teste ao vivo opcional contra o LiteLLM real (pulado sem as variáveis):
 *
 * - `STT_LIVE_URL`: URL base (ex.: https://litellm.exemplo);
 * - `STT_LIVE_KEY_FILE`: arquivo com a API key (nunca impressa);
 * - `STT_LIVE_WAVS`: WAVs PCM16 mono 16 kHz separados por `:` (ex.: frases em pt-BR);
 * - `STT_LIVE_MODEL`: modelo de áudio (padrão [DEFAULT_REMOTE_STT_MODEL]).
 *
 * Passa o áudio pelo mesmo caminho do app (PCM float → [encodeWav16] → multipart) e imprime
 * o texto e a latência de cada arquivo no relatório do teste.
 */
class LiteLlmTranscriptionLiveTest {

    @Test
    fun `transcreve WAVs reais pelo LiteLLM`() = runBlocking {
        val url = System.getenv("STT_LIVE_URL").orEmpty()
        val keyFile = System.getenv("STT_LIVE_KEY_FILE").orEmpty()
        val wavs = System.getenv("STT_LIVE_WAVS").orEmpty().split(':').filter { it.isNotBlank() }
        assumeTrue("STT_LIVE_URL/STT_LIVE_WAVS não definidos", url.isNotBlank() && wavs.isNotEmpty())
        val config = TranscriptionConfig(
            baseUrl = url,
            model = System.getenv("STT_LIVE_MODEL")?.takeIf { it.isNotBlank() } ?: DEFAULT_REMOTE_STT_MODEL,
            apiKey = keyFile.takeIf { it.isNotBlank() }?.let { File(it).readText().trim() },
        )
        val recognizer = RemoteSpeechRecognizer(OpenAiTranscriptionClient(), config)
        for (path in wavs) {
            val samples = readPcm16(File(path))
            val started = System.nanoTime()
            val text = recognizer.transcribe(samples, STT_SAMPLE_RATE)
            val ms = (System.nanoTime() - started) / 1_000_000
            println("stt-live ${File(path).name} (${samples.size / STT_SAMPLE_RATE.toFloat()} s, $ms ms): $text")
            assertTrue("texto vazio para $path", text.isNotBlank())
        }
    }

    /** PCM16 mono 16 kHz; procura o chunk `data` (cabeçalhos com chunks extras, como os do `say`). */
    private fun readPcm16(file: File): FloatArray {
        val bytes = file.readBytes()
        val buf = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)
        var pos = 12
        while (pos + 8 <= bytes.size) {
            val id = String(bytes, pos, 4, Charsets.US_ASCII)
            val size = buf.getInt(pos + 4)
            if (id == "data") {
                val n = minOf(size, bytes.size - pos - 8) / 2
                return FloatArray(n) { buf.getShort(pos + 8 + it * 2) / 32768f }
            }
            pos += 8 + size + (size and 1)
        }
        error("WAV sem chunk data: $file")
    }
}
