package com.tiago.androidassistant.audio.vad

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Engine fake com a mesma semântica do Vad do sherpa-onnx, decidindo fala por
 * amplitude: janela com |x| >= 0.5 é fala. Fala começa após [minSpeechWindows]
 * janelas e termina após [minSilenceWindows] de silêncio; corta em [maxSpeechWindows].
 */
private class FakeVadEngine(
    private val minSpeechWindows: Int = 2,
    private val minSilenceWindows: Int = 3,
    private val maxSpeechWindows: Int = Int.MAX_VALUE,
) : VadEngine {
    val received = mutableListOf<FloatArray>()
    private val queue = ArrayDeque<VadSegment>()
    private var position = 0L
    private var speechRun = 0
    private var silenceRun = 0
    private var segmentStart = -1L
    private val current = mutableListOf<Float>()
    var resets = 0
    var closed = false

    override fun acceptWaveform(samples: FloatArray) {
        received += samples
        val speech = samples.any { kotlin.math.abs(it) >= 0.5f }
        if (segmentStart < 0) {
            if (speech) {
                speechRun++
                current += samples.toList()
                if (speechRun >= minSpeechWindows) segmentStart = position - (current.size - samples.size)
            } else {
                speechRun = 0
                current.clear()
            }
        } else {
            current += samples.toList()
            silenceRun = if (speech) 0 else silenceRun + 1
            if (silenceRun >= minSilenceWindows) closeSegment() else if (current.size / samples.size >= maxSpeechWindows) {
                closeSegment()
                segmentStart = position + samples.size
            }
        }
        position += samples.size
    }

    private fun closeSegment() {
        queue += VadSegment(segmentStart, current.toFloatArray())
        current.clear()
        segmentStart = -1
        speechRun = 0
        silenceRun = 0
    }

    override fun isSpeechDetected() = segmentStart >= 0
    override fun pollSegment(): VadSegment? = queue.removeFirstOrNull()
    override fun flush() {
        if (segmentStart >= 0) closeSegment()
    }

    override fun reset() {
        resets++
        queue.clear(); current.clear(); segmentStart = -1; speechRun = 0; silenceRun = 0; position = 0
    }

    override fun close() {
        closed = true
    }
}

class VoiceActivityDetectorTest {

    private val w = 4 // janela pequena para os testes

    private fun silence(windows: Int) = FloatArray(windows * w)
    private fun speech(windows: Int) = FloatArray(windows * w) { 0.9f }

    @Test
    fun `reagrupa chunks de tamanhos arbitrarios em janelas exatas sem perder amostras`() {
        val engine = FakeVadEngine()
        val vad = VoiceActivityDetector(engine, windowSize = w)
        val input = FloatArray(4 * w + 3) { it.toFloat() / 100f }

        // 1 + 6 + 2 + 10 = 19 amostras
        vad.accept(input.copyOfRange(0, 1))
        vad.accept(input.copyOfRange(1, 7))
        vad.accept(input.copyOfRange(7, 9))
        vad.accept(input.copyOfRange(9, 19))

        assertEquals(4, engine.received.size)
        assertTrue(engine.received.all { it.size == w })
        vad.flush()
        assertEquals(3, engine.received.last().size) // resto entregue só no flush
        val all = engine.received.flatMap { it.toList() }.toFloatArray()
        assertArrayEquals(input, all, 0f)
    }

    @Test
    fun `chunk vazio nao gera nada`() {
        val engine = FakeVadEngine()
        val vad = VoiceActivityDetector(engine, w)
        assertTrue(vad.accept(FloatArray(0)).isEmpty())
        assertTrue(engine.received.isEmpty())
    }

    @Test
    fun `emite inicio e fim com o utterance acumulado`() {
        val vad = VoiceActivityDetector(FakeVadEngine(minSpeechWindows = 2, minSilenceWindows = 3), w)

        assertTrue(vad.accept(silence(5)).isEmpty())
        assertFalse(vad.inSpeech)

        val start = vad.accept(speech(2))
        assertEquals(listOf<VadEvent>(VadEvent.SpeechStarted), start)
        assertTrue(vad.inSpeech)

        assertTrue(vad.accept(speech(3) + silence(2)).isEmpty())
        val end = vad.accept(silence(1))
        assertEquals(1, end.size)
        val ended = end.single() as VadEvent.SpeechEnded
        assertEquals((2 + 3 + 3) * w, ended.utterance.size)
        assertEquals(5L * w, ended.startSample)
        assertFalse(vad.inSpeech)
    }

    @Test
    fun `um chunk grande com fala inteira gera inicio e fim na ordem`() {
        val vad = VoiceActivityDetector(FakeVadEngine(), w)
        val events = vad.accept(silence(2) + speech(4) + silence(4) + speech(3) + silence(3))
        assertEquals(4, events.size)
        assertEquals(VadEvent.SpeechStarted, events[0])
        assertTrue(events[1] is VadEvent.SpeechEnded)
        assertEquals(VadEvent.SpeechStarted, events[2])
        assertTrue(events[3] is VadEvent.SpeechEnded)
    }

    @Test
    fun `ruido curto abaixo do minSpeech nao abre fala`() {
        val vad = VoiceActivityDetector(FakeVadEngine(minSpeechWindows = 3), w)
        assertTrue(vad.accept(speech(2) + silence(5)).isEmpty())
    }

    @Test
    fun `corte por maxSpeech emite fim e reabre fala`() {
        val vad = VoiceActivityDetector(FakeVadEngine(minSpeechWindows = 1, maxSpeechWindows = 5), w)
        val events = vad.accept(speech(12))
        val kinds = events.map { if (it is VadEvent.SpeechEnded) "end" else "start" }
        assertEquals(listOf("start", "end", "start", "end", "start"), kinds)
        assertTrue(vad.inSpeech)
        assertTrue(events.filterIsInstance<VadEvent.SpeechEnded>().all { it.utterance.size == 5 * w })
    }

    @Test
    fun `flush fecha a fala em aberto`() {
        val vad = VoiceActivityDetector(FakeVadEngine(), w)
        vad.accept(speech(3))
        assertTrue(vad.inSpeech)
        val events = vad.flush()
        assertEquals(1, events.size)
        assertEquals(3 * w, (events.single() as VadEvent.SpeechEnded).utterance.size)
        assertFalse(vad.inSpeech)
    }

    @Test
    fun `segmento sem inicio observado ainda emite SpeechStarted antes do fim`() {
        // Engine que nunca reporta isSpeechDetected, só entrega o segmento pronto.
        val engine = object : VadEngine {
            var pending: VadSegment? = null
            override fun acceptWaveform(samples: FloatArray) {
                pending = VadSegment(0, samples)
            }
            override fun isSpeechDetected() = false
            override fun pollSegment() = pending.also { pending = null }
            override fun flush() {}
            override fun reset() {}
            override fun close() {}
        }
        val events = VoiceActivityDetector(engine, w).accept(speech(1))
        assertEquals(VadEvent.SpeechStarted, events[0])
        assertTrue(events[1] is VadEvent.SpeechEnded)
    }

    @Test
    fun `reset descarta janela parcial e estado`() {
        val engine = FakeVadEngine()
        val vad = VoiceActivityDetector(engine, w)
        vad.accept(speech(2) + FloatArray(2) { 0.9f })
        assertTrue(vad.inSpeech)
        vad.reset()
        assertFalse(vad.inSpeech)
        assertEquals(1, engine.resets)
        engine.received.clear()
        vad.flush()
        assertTrue(engine.received.isEmpty())
    }

    @Test
    fun `close fecha o engine`() {
        val engine = FakeVadEngine()
        VoiceActivityDetector(engine, w).close()
        assertTrue(engine.closed)
    }

    @Test
    fun `config padrao segue o plano`() {
        val c = VadConfig()
        assertEquals(0.5f, c.threshold)
        assertEquals(0.5f, c.minSilenceDurationSec)
        assertEquals(0.25f, c.minSpeechDurationSec)
        assertEquals(20f, c.maxSpeechDurationSec)
        assertEquals(512, c.windowSize)
        assertEquals(16_000, c.sampleRate)
    }

    @Test
    fun `pre-roll cola o audio anterior ao inicio do segmento`() {
        val vad = VoiceActivityDetector(
            FakeVadEngine(minSpeechWindows = 2, minSilenceWindows = 3),
            w,
            prerollSamples = 2 * w,
            historySamples = 100 * w,
        )
        // Silêncio "marcado" (abaixo do limiar de fala) para conferir o que entrou.
        val before = FloatArray(5 * w) { (it + 1) / 1000f }
        assertTrue(vad.accept(before).isEmpty())
        vad.accept(speech(4))
        val ended = vad.accept(silence(3)).filterIsInstance<VadEvent.SpeechEnded>().single()

        assertEquals((2 + 4 + 3) * w, ended.utterance.size)
        assertEquals(3L * w, ended.startSample) // início do pre-roll
        assertArrayEquals(before.copyOfRange(3 * w, 5 * w), ended.utterance.copyOfRange(0, 2 * w), 0f)
        assertTrue(ended.utterance.copyOfRange(2 * w, 6 * w).all { it == 0.9f })
    }

    @Test
    fun `pre-roll limitado ao audio desde o reset`() {
        val vad = VoiceActivityDetector(FakeVadEngine(), w, prerollSamples = 10 * w, historySamples = 100 * w)
        vad.accept(silence(1) + speech(3))
        val ended = vad.accept(silence(3)).filterIsInstance<VadEvent.SpeechEnded>().single()
        assertEquals(0L, ended.startSample)
        assertEquals((1 + 3 + 3) * w, ended.utterance.size)

        vad.reset()
        vad.accept(speech(3))
        val again = vad.accept(silence(3)).filterIsInstance<VadEvent.SpeechEnded>().single()
        assertEquals(0L, again.startSample)
        assertEquals((3 + 3) * w, again.utterance.size) // nada da sessão anterior
    }

    @Test
    fun `pre-roll so do que ainda esta no historico circular`() {
        // Histórico de 6 janelas: a fala de 4 + 3 de silêncio já empurrou o pre-roll para fora.
        val vad = VoiceActivityDetector(FakeVadEngine(), w, prerollSamples = 2 * w, historySamples = 6 * w)
        vad.accept(silence(5) + speech(4))
        val ended = vad.accept(silence(3)).filterIsInstance<VadEvent.SpeechEnded>().single()
        assertEquals(5L * w, ended.startSample)
        assertEquals((4 + 3) * w, ended.utterance.size)
    }

    @Test
    fun `sem pre-roll o segmento sai como o engine entregou`() {
        val vad = VoiceActivityDetector(FakeVadEngine(), w)
        vad.accept(silence(5) + speech(4))
        val ended = vad.accept(silence(3)).filterIsInstance<VadEvent.SpeechEnded>().single()
        assertEquals(5L * w, ended.startSample)
        assertEquals((4 + 3) * w, ended.utterance.size)
    }

    @Test
    fun `config padrao tem 300 ms de pre-roll e historico para a fala mais longa`() {
        val config = VadConfig()
        assertEquals(4_800, config.prerollSamples)
        assertTrue(config.historySamples > ((config.maxSpeechDurationSec + config.minSilenceDurationSec) * 16_000).toInt())
    }
}
