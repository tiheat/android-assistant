package com.tiago.androidassistant.audio

import com.tiago.androidassistant.e2e.Full
import android.os.Debug
import android.os.Process
import android.os.SystemClock
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.tiago.androidassistant.audio.wake.OnnxOwwInference
import com.tiago.androidassistant.audio.wake.OpenWakeWordDetector
import com.tiago.androidassistant.audio.wake.OwwModelStore
import com.tiago.androidassistant.audio.wake.WakeKeywords
import com.tiago.androidassistant.audio.wake.WakeWordDetection
import kotlinx.coroutines.runBlocking
import org.junit.AfterClass
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.BeforeClass
import org.junit.Test
import org.junit.runner.RunWith

/**
 * openWakeWord real (ONNX Runtime Android, modelos baixados de verdade) com "Hey Jarvis"
 * sintetizado e frases pt-BR, mais o custo de CPU em escuta contínua. Também prova que o ORT
 * Java convive com o sherpa-onnx (ORT estático) no mesmo processo. `adb logcat -s SttDevice`.
 */
@Full
@RunWith(AndroidJUnit4::class)
class OpenWakeWordDeviceTest {

    companion object {
        private lateinit var detector: OpenWakeWordDetector
        private val scores = mutableListOf<Float>()

        @JvmStatic
        @BeforeClass
        fun setUp() = runBlocking {
            val files = OwwModelStore.create(targetContext).ensureReady()
            detector = timed("OpenWakeWordDetector init") {
                OpenWakeWordDetector(OnnxOwwInference(files), onScore = { scores += it })
            }.first
        }

        @JvmStatic
        @AfterClass
        fun tearDown() {
            if (::detector.isInitialized) detector.close()
        }
    }

    private fun feed(audio: FloatArray): List<WakeWordDetection> {
        detector.reset()
        scores.clear()
        val found = mutableListOf<WakeWordDetection>()
        var pos = 0
        while (pos < audio.size) {
            val end = minOf(pos + AudioCapture.DEFAULT_CHUNK_SAMPLES, audio.size)
            found += detector.accept(audio.copyOfRange(pos, end))
            pos = end
        }
        return found
    }

    @Test
    fun detectaHeyJarvisSintetizado() {
        for (voice in listOf("alloy", "echo", "onyx")) {
            val wav = readWavAsset("wake/hey_jarvis_$voice.wav")
            val detections = feed(concat(lowNoise(2f), wav, lowNoise(1.5f, seed = 7)))
            log("OWW $voice: máx ${scores.maxOrNull()} $detections")
            assertEquals("voz $voice: $detections (máx ${scores.maxOrNull()})", 1, detections.size)
            assertEquals(WakeKeywords.HEY_JARVIS, detections[0].keyword)
        }
    }

    @Test
    fun naoDisparaComFalaComumNemRuido() {
        val audio = concat(
            lowNoise(2f),
            readWavAsset("stt/frase1.wav"),
            silence(0.5f),
            readWavAsset("stt/frase2.wav"),
            silence(0.5f),
            readWavAsset("stt/frase3.wav"),
            lowNoise(2f, seed = 3),
        )
        val detections = feed(audio)
        log("OWW negativos: máx ${scores.maxOrNull()}")
        assertTrue("falso positivo: $detections", detections.isEmpty())
    }

    @Test
    fun detectaDuasVezesSeparadasPeloRefratario() {
        val wav = readWavAsset("wake/hey_jarvis_alloy.wav")
        val detections = feed(concat(lowNoise(2f), wav, lowNoise(2f, seed = 2), wav, lowNoise(1f, seed = 4)))
        assertEquals("esperava 2 detecções: $detections", 2, detections.size)
    }

    /**
     * Custo em escuta contínua: 60 s de ruído baixo em tempo de CPU da thread (o que o
     * detector gasta por segundo de áudio = fração de um núcleo) e heap nativo do processo.
     */
    @Test
    fun custoDeCpuEMemoriaEmEscutaContinua() {
        val audio = lowNoise(60f, seed = 11)
        val nativeBefore = Debug.getNativeHeapAllocatedSize()
        val cpu0 = SystemClock.currentThreadTimeMillis()
        val wall0 = SystemClock.elapsedRealtime()
        feed(audio)
        val cpuMs = SystemClock.currentThreadTimeMillis() - cpu0
        val wallMs = SystemClock.elapsedRealtime() - wall0
        val core = cpuMs / 60_000.0 * 100
        log(
            "OWW custo: 60 s de áudio em ${wallMs} ms (CPU da thread ${cpuMs} ms ≈ ${"%.1f".format(core)}% de um núcleo), " +
                "heap nativo ${Debug.getNativeHeapAllocatedSize() / 1_048_576} MB (antes ${nativeBefore / 1_048_576} MB), pid ${Process.myPid()}",
        )
        assertTrue("mais lento que tempo real: $wallMs ms", wallMs < 60_000)
    }
}
