package com.tiago.androidassistant.audio.wake

import org.junit.Assert.assertEquals
import org.junit.Test
import java.io.File

/**
 * Exercita as classes de config reais do AAR sherpa-onnx 2.0.4 (sem JNI): garante que
 * nomes e assinaturas usados batem com o AAR. O KeywordSpotter só roda em device.
 */
class KwsConfigTest {

    @Test
    fun `config do KWS usa zipformer2, 16 kHz e caminhos absolutos`() {
        val files = KwsModelFiles(
            encoder = File("/m/enc.int8.onnx"),
            decoder = File("/m/dec.onnx"),
            joiner = File("/m/join.int8.onnx"),
            tokens = File("/m/tokens.txt"),
        )
        val config = buildKwsConfig(files, File("/f/wake/keywords.txt"))

        assertEquals(16_000, config.featConfig.sampleRate)
        assertEquals(80, config.featConfig.featureDim)
        val model = config.modelConfig
        assertEquals("/m/enc.int8.onnx", model.transducer.encoder)
        assertEquals("/m/dec.onnx", model.transducer.decoder)
        assertEquals("/m/join.int8.onnx", model.transducer.joiner)
        assertEquals("/m/tokens.txt", model.tokens)
        assertEquals("zipformer2", model.modelType)
        assertEquals("cpu", model.provider)
        assertEquals(1, model.numThreads)
        assertEquals("/f/wake/keywords.txt", config.keywordsFile)
        assertEquals(4, config.maxActivePaths)
        assertEquals(1.5f, config.keywordsScore)
        assertEquals(0.25f, config.keywordsThreshold)
        assertEquals(2, config.numTrailingBlanks)
    }
}
