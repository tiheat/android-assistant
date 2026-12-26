package com.tiago.androidassistant.audio

import android.os.Debug
import android.os.SystemClock
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.tiago.androidassistant.audio.wake.LiteRtMwwInference
import com.tiago.androidassistant.audio.wake.MicroWakeWordDetector
import com.tiago.androidassistant.audio.wake.MicroWakeWordModel
import com.tiago.androidassistant.audio.wake.MwwConfig
import com.tiago.androidassistant.audio.wake.WakeWordDetection
import com.tiago.androidassistant.e2e.Full
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.util.Base64
import kotlin.math.abs

/**
 * Wake word "oi, lume" com o LiteRT real e o modelo do APK, contra a referência Python
 * (`ai-edge-litert` 2.5.0 + pymicro-features; golden em `assets/wake/mww_v3_golden.json`, o mesmo
 * dos testes JVM). Prova também que o LiteRT convive com o sherpa-onnx (ORT estático) no mesmo
 * processo quando rodado junto com os outros testes. `adb logcat -s SttDevice`.
 */
@Full
@RunWith(AndroidJUnit4::class)
class MicroWakeWordDeviceTest {

    private class Clip(val name: String, val inputs: ByteArray, val raw: IntArray, val maxScore: Float)

    private val clips: List<Clip> by lazy {
        val text = InstrumentationRegistry.getInstrumentation().context.assets.open("wake/mww_v3_golden.json").use { it.readBytes().decodeToString() }
        Json.parseToJsonElement(text).jsonObject.map { (name, v) ->
            val o = v.jsonObject
            Clip(
                name,
                Base64.getDecoder().decode(o.getValue("inputs_i8_b64").jsonPrimitive.content),
                o.getValue("raw_u8").jsonArray.map { it.jsonPrimitive.int }.toIntArray(),
                o.getValue("max_score").jsonPrimitive.content.toFloat(),
            )
        }
    }

    private val model by lazy { MicroWakeWordModel.load(targetContext) }

    private fun feed(detector: MicroWakeWordDetector, audio: FloatArray): List<WakeWordDetection> {
        val found = mutableListOf<WakeWordDetection>()
        var pos = 0
        while (pos < audio.size) {
            val end = minOf(pos + AudioCapture.DEFAULT_CHUNK_SAMPLES, audio.size)
            found += detector.accept(audio.copyOfRange(pos, end))
            pos = end
        }
        return found
    }

    /** As entradas int8 do Python, direto no LiteRT do app: saídas uint8 iguais (±[RAW_TOLERANCE]). */
    @Test
    fun saidasDoLiteRtBatemComOPython() {
        var worst = 0
        for (clip in clips) {
            val inference = LiteRtMwwInference(model)
            try {
                val n = MicroWakeWordDetector.SLICES * 40
                for (i in clip.raw.indices) {
                    val got = inference.invoke(clip.inputs.copyOfRange(i * n, (i + 1) * n))
                    val d = abs(got - clip.raw[i])
                    worst = maxOf(worst, d)
                    assertTrue("${clip.name}[$i]: LiteRT $got, Python ${clip.raw[i]}", d <= RAW_TOLERANCE)
                }
            } finally {
                inference.close()
            }
        }
        log("MWW paridade LiteRT 1.4.2 × ai-edge-litert 2.5.0: maior |Δ| = $worst (de 255) em ${clips.size} WAVs")
    }

    /** Caminho completo do app (frontend Kotlin + LiteRT) nos WAVs: positivos disparam, negativos não. */
    @Test
    fun positivosDisparamENegativosNao() {
        for (clip in clips) {
            val scores = mutableListOf<Float>()
            val det = MicroWakeWordDetector(LiteRtMwwInference(model), MwwConfig(), onScore = { scores += it })
            try {
                val hits = feed(det, readWavAsset("wake/${clip.name}"))
                log("MWW ${clip.name}: máx ${scores.maxOrNull()} (Python ${clip.maxScore}) $hits")
                assertEquals("${clip.name}: máx ${scores.maxOrNull()} × Python ${clip.maxScore}", clip.maxScore >= 0.5f, hits.isNotEmpty())
                assertEquals(clip.maxScore, scores.max(), 0.02f)
            } finally {
                det.close()
            }
        }
    }

    @Test
    fun naoDisparaComFrasesPtBrNemRuido() {
        val det = MicroWakeWordDetector(LiteRtMwwInference(model))
        try {
            val audio = concat(
                lowNoise(2f),
                readWavAsset("stt/frase1.wav"),
                silence(0.5f),
                readWavAsset("stt/frase2.wav"),
                silence(0.5f),
                readWavAsset("stt/frase3.wav"),
                lowNoise(2f, seed = 3),
            )
            val hits = feed(det, audio)
            assertTrue("falso positivo: $hits", hits.isEmpty())
        } finally {
            det.close()
        }
    }

    @Test
    fun detectaDuasVezesSeparadasPeloRefratarioEResetZeraOEstado() {
        val wav = readWavAsset("wake/oi_lume_dora.wav")
        val det = MicroWakeWordDetector(LiteRtMwwInference(model))
        try {
            val audio = concat(lowNoise(1f), wav, lowNoise(2f, seed = 2), wav, lowNoise(1f, seed = 4))
            val first = feed(det, audio)
            assertEquals("esperava 2 detecções: $first", 2, first.size)
            det.reset()
            assertEquals("reset deve repetir o resultado", first, feed(det, audio))
        } finally {
            det.close()
        }
    }

    /** Custo em escuta contínua: 60 s de ruído baixo, tempo de CPU da thread e heap nativo. */
    @Test
    fun custoDeCpuEMemoriaEmEscutaContinua() {
        val audio = lowNoise(60f, seed = 11)
        val det = MicroWakeWordDetector(LiteRtMwwInference(model))
        try {
            val nativeBefore = Debug.getNativeHeapAllocatedSize()
            val cpu0 = SystemClock.currentThreadTimeMillis()
            val wall0 = SystemClock.elapsedRealtime()
            feed(det, audio)
            val cpuMs = SystemClock.currentThreadTimeMillis() - cpu0
            val wallMs = SystemClock.elapsedRealtime() - wall0
            log(
                "MWW custo: 60 s de áudio em $wallMs ms (CPU da thread $cpuMs ms ≈ ${"%.2f".format(cpuMs / 600.0)}% de um núcleo), " +
                    "heap nativo ${Debug.getNativeHeapAllocatedSize() / 1_048_576} MB (antes ${nativeBefore / 1_048_576} MB)",
            )
            assertTrue("mais lento que tempo real: $wallMs ms", wallMs < 60_000)
        } finally {
            det.close()
        }
    }

    private companion object {
        /** Kernels int8 do LiteRT 1.4.2 × 2.5.0: arredondamento pode diferir em 1 LSB. */
        const val RAW_TOLERANCE = 2
    }
}
