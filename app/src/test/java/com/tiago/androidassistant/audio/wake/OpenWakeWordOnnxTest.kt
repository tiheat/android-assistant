package com.tiago.androidassistant.audio.wake

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.BeforeClass
import org.junit.Test
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.Locale

/**
 * openWakeWord de verdade (ONNX Runtime desktop) nos WAVs do repositório: "Hey Jarvis"
 * sintetizado (`androidTest/assets/wake`) e frases pt-BR (`androidTest/assets/stt`).
 * Os modelos vêm de `mise run oww-models` (system property `oww.models`); sem eles, pula.
 *
 * Com `OWW_USER_WAV=/caminho/kws_last.wav` imprime a curva de picos de score do WAV
 * (calibração com gravações reais do device), sem asserção.
 */
class OpenWakeWordOnnxTest {

    companion object {
        private val modelsDir = System.getProperty("oww.models")?.let(::File)
        private var files: OwwModelFiles? = null

        @JvmStatic
        @BeforeClass
        fun setUp() {
            val dir = modelsDir ?: return
            val f = OwwModelFiles(
                melspectrogram = File(dir, "melspectrogram.onnx"),
                embedding = File(dir, "embedding_model.onnx"),
                wakeWord = File(dir, "hey_jarvis_v0.1.onnx"),
            )
            if (f.melspectrogram.isFile && f.embedding.isFile && f.wakeWord.isFile) files = f
        }

        private val ASSETS = File("src/androidTest/assets")

        /** WAV PCM16 mono 16 kHz → float [-1, 1] (procura o chunk `data`). */
        fun readWav(file: File): FloatArray {
            val b = ByteBuffer.wrap(file.readBytes()).order(ByteOrder.LITTLE_ENDIAN)
            var pos = 12
            while (pos + 8 <= b.limit()) {
                val id = String(ByteArray(4) { b.get(pos + it) })
                val size = b.getInt(pos + 4)
                if (id == "data") {
                    val n = minOf(size, b.limit() - pos - 8) / 2
                    return FloatArray(n) { b.getShort(pos + 8 + it * 2) / 32768f }
                }
                pos += 8 + size + (size and 1)
            }
            error("WAV sem chunk data: $file")
        }

        private fun noise(seconds: Float, seed: Int = 1): FloatArray {
            val r = java.util.Random(seed.toLong())
            return FloatArray((seconds * 16_000).toInt()) { (r.nextGaussian() * 0.001).toFloat() }
        }
    }

    private fun detector(scores: MutableList<Float>, threshold: Float = 0.5f): OpenWakeWordDetector {
        assumeTrue("modelos openWakeWord ausentes (mise run oww-models)", files != null)
        return OpenWakeWordDetector(OnnxOwwInference(files!!), OwwConfig(threshold = threshold), onScore = { scores += it })
    }

    /** Alimenta em blocos de 100 ms como o AudioCapture. */
    private fun OpenWakeWordDetector.feed(audio: FloatArray): List<WakeWordDetection> {
        val out = mutableListOf<WakeWordDetection>()
        var pos = 0
        while (pos < audio.size) {
            val end = minOf(pos + 1600, audio.size)
            out += accept(audio.copyOfRange(pos, end))
            pos = end
        }
        return out
    }

    @Test
    fun `dispara com Hey Jarvis sintetizado`() {
        for (voice in listOf("samantha", "daniel", "eddy")) {
            val scores = mutableListOf<Float>()
            val wav = readWav(File(ASSETS, "wake/hey_jarvis_$voice.wav"))
            val detections = detector(scores).use { it.feed(noise(2f) + wav + noise(1.5f, seed = 7)) }
            println(String.format(Locale.ROOT, "oww %s: max %.3f detecções %s", voice, scores.max(), detections))
            assertEquals("voz $voice: esperava 1 detecção (máx ${scores.max()})", 1, detections.size)
        }
    }

    @Test
    fun `nao dispara com frases em portugues nem ruido`() {
        val scores = mutableListOf<Float>()
        val audio = noise(2f) + (1..3).map { readWav(File(ASSETS, "stt/frase$it.wav")) + noise(0.5f, seed = it) }
            .reduce(FloatArray::plus) + noise(2f, seed = 9)
        val detections = detector(scores).use { it.feed(audio) }
        println(String.format(Locale.ROOT, "oww negativos pt: max %.3f", scores.max()))
        assertTrue("falso positivo: $detections (máx ${scores.max()})", detections.isEmpty())
        assertTrue("score alto demais em fala pt: ${scores.max()}", scores.max() < 0.3f)
    }

    /**
     * Calibração (opcional): `OWW_USER_WAV` = um WAV ou uma pasta de WAVs (ex.: `files/diag/collect`
     * puxado do device com `mise run wake-diag-pull`). Imprime cada pico de score > 0.1 com o
     * instante e, no fim, quantos picos cairiam acima de cada limiar candidato.
     */
    @Test
    fun `picos de score dos WAVs do usuario (opcional)`() {
        val path = System.getProperty("oww.userWav")?.let(::File)
        assumeTrue("defina OWW_USER_WAV para rodar", path != null && path.exists())
        val wavs = if (path!!.isDirectory) path.listFiles { f -> f.name.endsWith(".wav") }!!.sorted() else listOf(path)
        val peaks = mutableListOf<Float>()
        for (wav in wavs) {
            val scores = mutableListOf<Float>()
            val detections = detector(scores).use { it.feed(readWav(wav)) }
            var i = 0
            while (i < scores.size) {
                if (scores[i] > 0.1f) {
                    var j = i
                    var peak = 0f
                    while (j < scores.size && scores[j] > 0.1f) peak = maxOf(peak, scores[j++])
                    // O 1º score sai no bloco 16 (1,28 s).
                    println(String.format(Locale.ROOT, "oww %s: pico %.3f em %.2f s", wav.name, peak, (i + 16) * 0.08))
                    peaks += peak
                    i = j
                } else {
                    i++
                }
            }
            println("oww ${wav.name}: detecções (limiar 0.5) ${detections.map { it.offsetMillis }} ms")
        }
        for (t in listOf(0.2f, 0.3f, 0.4f, 0.5f, 0.6f, 0.7f, 0.8f)) {
            println(String.format(Locale.ROOT, "oww limiar %.1f: %d picos acima (de %d)", t, peaks.count { it >= t }, peaks.size))
        }
    }
}
