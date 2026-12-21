package com.tiago.androidassistant.audio.wake

import kotlinx.coroutines.flow.first
import kotlinx.coroutines.async
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.io.File

class WakeWordTest {

    /** Engine fake: 1 "frame" a cada 160 amostras; dispara no decode dos frames em [fireAt] (1-based). */
    private class FakeEngine(private val fireAt: Set<Int>, private val keyword: String = "HEY_JARVIS") : KwsEngine {
        var buffered = 0
        var frame = 0
        var resets = 0
        var closed = 0
        private var hit = false

        override fun acceptWaveform(samples: FloatArray) {
            buffered += samples.size
        }

        override fun isReady() = buffered >= 160

        override fun decode() {
            buffered -= 160
            frame++
            hit = frame in fireAt
        }

        override fun keyword() = if (hit) keyword else ""

        override fun reset() {
            resets++
            hit = false
        }

        override fun close() {
            closed++
        }
    }

    @Test
    fun `detecta, reseta o stream e emite no flow`() = runBlocking {
        val engine = FakeEngine(fireAt = setOf(5))
        val det = KwsWakeWordDetector(engine, refractorySamples = 0)
        val next = async(start = CoroutineStart.UNDISPATCHED) { det.detections.first() }

        assertTrue(det.accept(FloatArray(640)).isEmpty()) // frames 1..4
        val hits = det.accept(FloatArray(320)) // frames 5..6
        assertEquals(listOf(WakeWordDetection("HEY_JARVIS", 960)), hits)
        assertEquals(1, engine.resets)
        assertEquals(60, hits[0].offsetMillis)
        assertEquals(hits[0], withTimeout(1_000) { next.await() })
    }

    @Test
    fun `periodo refratario ignora disparos repetidos`() {
        val engine = FakeEngine(fireAt = setOf(2, 3, 30))
        val det = KwsWakeWordDetector(engine, refractorySamples = 16_000 / 4) // 250 ms
        val hits = (1..40).flatMap { det.accept(FloatArray(160)) }
        // Frame 3 (10 ms depois do 2) é ignorado; frame 30 (280 ms depois) passa.
        assertEquals(listOf(320L, 4_800L), hits.map { it.sampleOffset })
        assertEquals(3, engine.resets) // o stream é resetado mesmo quando ignora
    }

    @Test
    fun `reset zera o offset e close libera uma vez`() {
        val engine = FakeEngine(fireAt = setOf(1))
        val det = KwsWakeWordDetector(engine)
        det.accept(FloatArray(160))
        det.reset()
        assertTrue(det.accept(FloatArray(0)).isEmpty())
        det.close()
        det.close()
        assertEquals(1, engine.closed)
        try {
            det.accept(FloatArray(160))
            fail("accept depois de close deveria falhar")
        } catch (_: IllegalStateException) {
        }
    }

    @Test
    fun `keywords do asset sao HEY JARVIS em tokens validos do modelo`() {
        val asset = File("src/main/assets/${WakeKeywords.ASSET_PATH}")
        val entries = WakeKeywords.parse(asset.readText())
        assertEquals(1, entries.size)
        val e = entries.single()
        assertEquals(listOf("▁HE", "Y", "▁JA", "R", "VI", "S"), e.tokens)
        assertEquals(1.5f, e.boost)
        assertEquals(0.25f, e.threshold)
        assertEquals(WakeKeywords.HEY_JARVIS, e.name)

        // tokens.txt do gigaspeech-3.3M (cópia em test/resources) contém todos os tokens.
        val vocab = javaClass.getResource("/kws/tokens.txt")!!.readText()
            .lineSequence().filter { it.isNotBlank() }.map { it.substringBeforeLast(' ') }.toSet()
        assertEquals(500, vocab.size)
        assertTrue(e.tokens.all { it in vocab })
    }

    @Test
    fun `parse de keyword sem parametros e erros de formato`() {
        val e = WakeKeywords.parseLine("▁GO ▁HOME")
        assertEquals(listOf("▁GO", "▁HOME"), e.tokens)
        assertNull(e.boost)
        assertNull(e.threshold)
        assertNull(e.name)
        for (bad in listOf(":1.5 @X", "▁A :x", "▁A #", "▁A @", "▁A @X ▁B")) {
            try {
                WakeKeywords.parseLine(bad)
                fail("deveria rejeitar: $bad")
            } catch (_: IllegalArgumentException) {
            }
        }
    }
}
