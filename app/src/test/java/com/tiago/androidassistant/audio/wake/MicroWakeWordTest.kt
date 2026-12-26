package com.tiago.androidassistant.audio.wake

import com.tiago.androidassistant.core.WakeDiagConfig
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.io.File
import java.security.MessageDigest

/**
 * Detector "oi, lume" na JVM. O LiteRT não roda na JVM desktop, então a inferência é um fake que
 * **devolve a saída uint8 da referência Python** (golden do `tools/wakeword/golden.py` em `androidTest/assets/wake/mww_v3_golden.json`) e confere
 * que recebeu exatamente as mesmas entradas int8. Assim todo o caminho Kotlin (int16, frontend,
 * quantização, fatias de 30 ms, média de 5, limiar, refratário) é comparado com o Python; o
 * LiteRT real é conferido no MicroWakeWordDeviceTest.
 */
class MicroWakeWordTest {

    /** Devolve [raw] em ordem e confere as entradas contra [inputs] (3 × 40 por inferência). */
    private class GoldenInference(private val inputs: ByteArray, private val raw: IntArray) : MwwInference {
        var calls = 0
        var resets = 0
        var closed = 0
        override fun invoke(input: ByteArray): Int {
            // O golden não processa o último bloco que fecha no fim do arquivo: além dele, silêncio.
            if (calls >= raw.size) return 0.also { calls++ }
            val n = input.size
            val expected = inputs.copyOfRange(calls * n, (calls + 1) * n)
            assertArrayEquals("entrada int8 da inferência $calls", expected, input)
            return raw[calls++]
        }

        override fun reset() {
            resets++
            calls = 0
        }

        override fun close() {
            closed++
        }
    }

    /** Saída fixa [value] em toda inferência. */
    private class ConstInference(var value: Int) : MwwInference {
        var calls = 0
        override fun invoke(input: ByteArray): Int = value.also { calls++ }
        override fun reset() = Unit
        override fun close() = Unit
    }

    /** Alimenta em blocos de 100 ms (1600 amostras), como o AudioCapture. */
    private fun WakeWordDetector.feed(audio: FloatArray, block: Int = 1600): List<WakeWordDetection> {
        val out = mutableListOf<WakeWordDetection>()
        var pos = 0
        while (pos < audio.size) {
            val end = minOf(pos + block, audio.size)
            out += accept(audio.copyOfRange(pos, end))
            pos = end
        }
        return out
    }

    @Test
    fun `scores batem com a referencia Python em todos os WAVs`() {
        for (clip in MwwGolden.clips) {
            val inference = GoldenInference(clip.inputs, clip.rawU8)
            val scores = mutableListOf<Float>()
            val det = MicroWakeWordDetector(inference, MwwConfig(threshold = 2f), onScore = { scores += it })
            // O golden ignora o último bloco que fecha no fim do arquivo; aqui o áudio inteiro entra.
            det.feed(MwwGolden.floats(MwwGolden.pcm(clip)))
            assertTrue("${clip.name}: ${scores.size} scores, golden ${clip.scores.size}", scores.size >= clip.scores.size)
            for (i in clip.scores.indices) {
                assertEquals("${clip.name}: score $i", clip.scores[i], scores[i], SCORE_TOLERANCE)
            }
        }
    }

    @Test
    fun `positivos disparam e negativos nao, no limiar 0,5`() {
        for (clip in MwwGolden.clips) {
            val det = MicroWakeWordDetector(GoldenInference(clip.inputs, clip.rawU8))
            val hits = det.feed(MwwGolden.floats(MwwGolden.pcm(clip)))
            val expected = clip.maxScore >= 0.5f
            assertEquals("${clip.name} (máx ${clip.maxScore})", expected, hits.isNotEmpty())
            if (expected) {
                assertEquals(1, hits.size)
                assertEquals(MicroWakeWordModel.KEYWORD, hits[0].keyword)
                // Disparo depois do começo da fala (1,0 s de padding) e antes do fim do clipe.
                assertTrue(hits[0].offsetMillis in 1_000..clip.samples() * 1000L / 16_000)
            }
        }
    }

    private fun MwwGolden.Clip.samples(): Int = MwwGolden.pcm(this).size

    @Test
    fun `boi lume dispara a 0,5 e nao a 0,7 (risco conhecido de frases parecidas)`() {
        val clip = MwwGolden.clips.single { it.name == "neg_boi_lume.wav" }
        assertTrue(clip.maxScore in 0.5f..0.7f)
        val at05 = MicroWakeWordDetector(GoldenInference(clip.inputs, clip.rawU8), MwwConfig(threshold = 0.5f))
        assertEquals(1, at05.feed(MwwGolden.floats(MwwGolden.pcm(clip))).size)
        val at07 = MicroWakeWordDetector(GoldenInference(clip.inputs, clip.rawU8), MwwConfig(threshold = 0.7f))
        assertTrue(at07.feed(MwwGolden.floats(MwwGolden.pcm(clip))).isEmpty())
    }

    @Test
    fun `uma inferencia a cada 30 ms e a primeira so depois de 3 fatias`() {
        val inf = ConstInference(0)
        val det = MicroWakeWordDetector(inf)
        det.accept(FloatArray(160 * 4)) // 4 blocos de 10 ms: 2 fatias (a janela pede 30 ms)
        assertEquals(0, inf.calls)
        det.accept(FloatArray(160)) // 3ª fatia
        assertEquals(1, inf.calls)
        det.accept(FloatArray(480 * 10))
        assertEquals(11, inf.calls)
    }

    @Test
    fun `media movel de 5 com zeros no comeco`() {
        val inf = ConstInference(255)
        val scores = mutableListOf<Float>()
        val det = MicroWakeWordDetector(inf, MwwConfig(threshold = 2f), onScore = { scores += it })
        det.accept(FloatArray(160 * 2 + 480 * 6))
        assertEquals(listOf(0.2f, 0.4f, 0.6f, 0.8f, 1f, 1f), scores.map { (it * 10).toInt() / 10f })
    }

    @Test
    fun `limiar e refratario de 1,5 s`() = runBlocking {
        val inf = ConstInference(255)
        val det = MicroWakeWordDetector(inf, MwwConfig(threshold = 0.5f, refractoryMs = 1_500))
        val next = async(start = CoroutineStart.UNDISPATCHED) { det.detections.first() }
        // Score 0,2/0,4/0,6: dispara na 3ª inferência (3 × 30 ms + 20 ms de janela).
        val first = det.accept(FloatArray(160 * 2 + 480 * 3))
        assertEquals(1, first.size)
        assertEquals(320L + 1440L, first[0].sampleOffset)
        assertEquals(first[0], withTimeout(1_000) { next.await() })
        // Score alto contínuo: nada por 1,5 s; dispara de novo na inferência que fecha 1,5 s.
        assertTrue(det.accept(FloatArray(24_000 - 480)).isEmpty())
        val again = det.accept(FloatArray(480))
        assertEquals(1, again.size)
        assertEquals(first[0].sampleOffset + 24_000, again[0].sampleOffset)
    }

    @Test
    fun `reset zera frontend, estado do modelo e refratario e close uma vez`() {
        val clip = MwwGolden.clips.single { it.name == "oi_lume_dora.wav" }
        val inf = GoldenInference(clip.inputs, clip.rawU8)
        val det = MicroWakeWordDetector(inf)
        val audio = MwwGolden.floats(MwwGolden.pcm(clip))
        val a = det.feed(audio.copyOf(audio.size - 1600)) // sem o último bloco (fora do golden)
        det.reset()
        assertEquals(1, inf.resets)
        val b = det.feed(audio.copyOf(audio.size - 1600))
        assertEquals(a, b) // mesmo offset: contexto e refratário zerados
        det.close()
        det.close()
        assertEquals(1, inf.closed)
        try {
            det.accept(FloatArray(10))
            fail("fechado")
        } catch (_: IllegalStateException) {
        }
    }

    @Test
    fun `blocos de qualquer tamanho dao o mesmo resultado`() {
        val clip = MwwGolden.clips.single { it.name == "oi_lume_alex.wav" }
        val audio = MwwGolden.floats(MwwGolden.pcm(clip))
        fun run(block: Int): List<Float> {
            val s = mutableListOf<Float>()
            val det = MicroWakeWordDetector(GoldenInference(clip.inputs, clip.rawU8), MwwConfig(threshold = 2f), onScore = { s += it })
            det.feed(audio.copyOf(clip.frames * 160 + 320), block)
            return s
        }
        val ref = run(1600)
        for (block in listOf(1, 7, 160, 333, 4096)) assertEquals("bloco $block", ref, run(block))
    }

    @Test
    fun `modelo empacotado e o v3 com SHA-256 e tamanho fixos`() {
        val bytes = MwwGolden.MODEL.readBytes()
        assertEquals(MicroWakeWordModel.BYTES, bytes.size)
        val sha = MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }
        assertEquals(MicroWakeWordModel.SHA256, sha)
        MicroWakeWordModel.fromBytes(bytes) // não lança
        try {
            MicroWakeWordModel.fromBytes(bytes.copyOf().also { it[100] = (it[100] + 1).toByte() })
            fail("esperava IOException")
        } catch (_: java.io.IOException) {
        }
    }

    @Test
    fun `wake conf ajusta limiar, refratario e janela`() {
        val c = WakeDiagConfig.parse("threshold=0.7\nrefractory_ms=900\nwindow=3\ncollect=1\n").applyTo(MwwConfig())
        assertEquals(MwwConfig(threshold = 0.7f, refractoryMs = 900, slidingWindow = 3), c)
        // Acima de 1 desliga o disparo (coleta guiada); fora da faixa é ignorado.
        assertEquals(1.1f, WakeDiagConfig.parse("threshold=1.1").applyTo(MwwConfig()).threshold)
        assertEquals(MwwConfig(), WakeDiagConfig.parse("threshold=3\nrefractory_ms=-1\nwindow=0").applyTo(MwwConfig()))
        val off = MicroWakeWordDetector(ConstInference(255), WakeDiagConfig.parse("threshold=1.1").applyTo(MwwConfig()))
        assertTrue(off.accept(FloatArray(16_000)).isEmpty())
    }

    @Test
    fun `modelos da wake word antiga sao apagados e o resto fica`() {
        val dir = kotlin.io.path.createTempDirectory("files").toFile()
        try {
            File(dir, "models/oww-0.5.1").mkdirs()
            File(dir, "models/oww-0.5.1/hey_jarvis_v0.1.onnx").writeText("x")
            File(dir, "models/kws-gigaspeech-3.3M").mkdirs()
            File(dir, "wake").mkdirs()
            File(dir, "wake/keywords.txt").writeText("x")
            File(dir, "models/whisper-tiny").mkdirs()
            assertEquals(listOf("models/oww-0.5.1", "models/kws-gigaspeech-3.3M", "wake/keywords.txt"), LegacyWakeModels.purge(dir))
            assertTrue(File(dir, "models/whisper-tiny").isDirectory)
            assertEquals(emptyList<String>(), LegacyWakeModels.purge(dir))
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun `nenhum fixture e audio de usuario (so TTS Kokoro documentado)`() {
        val names = MwwGolden.ASSETS.listFiles { f: File -> f.extension == "wav" }!!.map { it.name }.sorted()
        assertEquals(MwwGolden.clips.map { it.name }.sorted(), names)
        assertEquals(6, MwwGolden.clips.size)
    }

    private companion object {
        /** Média de 5 floats: ordem de soma diferente do `np.convolve` (float32). */
        const val SCORE_TOLERANCE = 1e-5f
    }
}
