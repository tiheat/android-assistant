package com.tiago.androidassistant.audio.wake

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class OpenWakeWordTest {

    /**
     * Inferência fake: o mel devolve 8 frames por bloco (como o modelo real com 1280 + 480
     * amostras) com o valor da última amostra, o embedding é zero e o classificador devolve o
     * próximo de [scores] (depois [fallback]).
     */
    private class FakeInference(private val scores: List<Float> = emptyList(), private val fallback: Float = 0f) : OwwInference {
        val melInputs = mutableListOf<Int>()
        val embeddingWindows = mutableListOf<Array<FloatArray>>()
        var classified = 0
        var closed = false

        override fun melspectrogram(samples: FloatArray): Array<FloatArray> {
            melInputs += samples.size
            // 8 frames por chamada (o modelo real dá (n - 400) / 160 + 1 = 8 para 1760 amostras), valor = 1º sample.
            return Array(8) { FloatArray(OpenWakeWordDetector.MEL_BINS) { samples.last() } }
        }

        override fun embedding(window: Array<FloatArray>): FloatArray {
            embeddingWindows += window
            return FloatArray(OpenWakeWordDetector.EMBEDDING_DIM)
        }

        override fun classify(features: Array<FloatArray>): Float {
            assertEquals(OpenWakeWordDetector.FEATURE_WINDOW, features.size)
            return scores.getOrElse(classified++) { fallback }
        }

        override fun close() {
            closed = true
        }
    }

    private fun blocks(n: Int, value: Float = 0f) = FloatArray(n * OpenWakeWordDetector.BLOCK) { value }

    @Test
    fun `processa em blocos de 1280 com contexto de 480 independente do tamanho dos chunks`() {
        val inference = FakeInference()
        val d = OpenWakeWordDetector(inference)
        val audio = blocks(4)
        var pos = 0
        for (chunk in listOf(1600, 1, 999, 1600, 920)) { // 5120 amostras em chunks irregulares
            d.accept(audio.copyOfRange(pos, pos + chunk))
            pos += chunk
        }
        assertEquals(listOf(1280, 1760, 1760, 1760), inference.melInputs)
        assertEquals(4, inference.embeddingWindows.size)
        assertTrue(inference.embeddingWindows.all { it.size == OpenWakeWordDetector.MEL_WINDOW })
    }

    @Test
    fun `mel transformado x div 10 mais 2 e janela inicial com 1`() {
        val inference = FakeInference()
        val d = OpenWakeWordDetector(inference)
        d.accept(blocks(1, value = 0.5f)) // 0.5 * 32768 = 16384 → 16384 / 10 + 2
        val window = inference.embeddingWindows.single()
        assertEquals(1f, window.first()[0], 0f) // ainda é o preenchimento inicial
        assertEquals(16384f / 10f + 2f, window.last()[0], 1e-2f)
    }

    @Test
    fun `so classifica com 16 embeddings reais e dispara no limiar`() {
        val scores = mutableListOf<Float>()
        val inference = FakeInference(scores = listOf(0.2f, 0.49f, 0.5f, 0.9f))
        val d = OpenWakeWordDetector(inference, OwwConfig(threshold = 0.5f), onScore = { scores += it })
        assertTrue(d.accept(blocks(15)).isEmpty())
        assertEquals(0, inference.classified)
        val detections = d.accept(blocks(4))
        assertEquals(listOf(0.2f, 0.49f, 0.5f, 0.9f), scores)
        // 0.5 dispara; 0.9 logo depois cai no refratário.
        assertEquals(1, detections.size)
        assertEquals(WakeKeywords.HEY_JARVIS, detections[0].keyword)
        assertEquals(18L * OpenWakeWordDetector.BLOCK, detections[0].sampleOffset)
    }

    @Test
    fun `refratario segura disparos seguidos e libera depois`() {
        val d = OpenWakeWordDetector(FakeInference(fallback = 0.99f), OwwConfig(refractoryMs = 800))
        // 800 ms = 10 blocos de 80 ms: dispara no bloco 16, depois no 26, 36...
        val detections = d.accept(blocks(36))
        assertEquals(listOf(16L, 26L, 36L), detections.map { it.sampleOffset / OpenWakeWordDetector.BLOCK })
    }

    @Test
    fun `reset descarta contexto e exige nova janela`() {
        val inference = FakeInference(fallback = 0.99f)
        val d = OpenWakeWordDetector(inference)
        assertEquals(1, d.accept(blocks(16)).size)
        d.reset()
        assertTrue(d.accept(blocks(15)).isEmpty())
        assertEquals(1, d.accept(blocks(1)).size) // refratário zerado pelo reset
        assertEquals(1280, inference.melInputs[16]) // sem contexto do áudio de antes
    }

    @Test
    fun `close fecha a inferencia uma vez e bloqueia uso`() {
        val inference = FakeInference()
        val d = OpenWakeWordDetector(inference)
        d.close()
        d.close()
        assertTrue(inference.closed)
        try {
            d.accept(FloatArray(10))
            throw AssertionError("esperava IllegalStateException")
        } catch (_: IllegalStateException) {
        }
    }
}
