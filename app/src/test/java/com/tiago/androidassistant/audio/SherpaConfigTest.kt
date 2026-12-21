package com.tiago.androidassistant.audio

import com.tiago.androidassistant.audio.stt.WhisperModelFiles
import com.tiago.androidassistant.audio.stt.buildWhisperRecognizerConfig
import com.tiago.androidassistant.audio.vad.VadConfig
import com.tiago.androidassistant.audio.vad.buildSileroVadConfig
import org.junit.Assert.assertEquals
import org.junit.Test
import java.io.File

/**
 * Exercita as classes de configuração reais do AAR sherpa-onnx 2.0.4 (data classes
 * Kotlin, sem JNI). Garante que os nomes/assinaturas usados batem com o AAR.
 * Inferência nativa (OfflineRecognizer/Vad) só roda em device/emulador.
 */
class SherpaConfigTest {

    @Test
    fun `config do whisper usa pt, greedy_search e caminhos absolutos`() {
        val files = WhisperModelFiles(File("/m/enc.onnx"), File("/m/dec.onnx"), File("/m/tokens.txt"))
        val config = buildWhisperRecognizerConfig(files)

        assertEquals("greedy_search", config.decodingMethod)
        assertEquals(16_000, config.featConfig.sampleRate)
        assertEquals(80, config.featConfig.featureDim)
        val model = config.modelConfig
        assertEquals("pt", model.whisper.language)
        assertEquals("transcribe", model.whisper.task)
        assertEquals("/m/enc.onnx", model.whisper.encoder)
        assertEquals("/m/dec.onnx", model.whisper.decoder)
        assertEquals("/m/tokens.txt", model.tokens)
        assertEquals("whisper", model.modelType)
        assertEquals("cpu", model.provider)
        assertEquals(2, model.numThreads)
    }

    @Test
    fun `config do silero usa os parametros do plano`() {
        val config = buildSileroVadConfig(File("/m/silero_vad.onnx"), VadConfig())
        val silero = config.sileroVadModelConfig

        assertEquals("/m/silero_vad.onnx", silero.model)
        assertEquals(0.5f, silero.threshold)
        assertEquals(0.5f, silero.minSilenceDuration)
        assertEquals(0.25f, silero.minSpeechDuration)
        assertEquals(20f, silero.maxSpeechDuration)
        assertEquals(512, silero.windowSize)
        assertEquals(16_000, config.sampleRate)
        assertEquals(1, config.numThreads)
    }
}
