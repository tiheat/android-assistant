package com.tiago.androidassistant.audio

import com.tiago.androidassistant.e2e.Full
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.tiago.androidassistant.audio.wake.KwsModelStore
import com.tiago.androidassistant.audio.wake.SherpaKwsWakeWordDetector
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
 * KWS real (sherpa-onnx, modelo gigaspeech 3.3M) com "Hey Jarvis" sintetizado pelo TTS
 * `gpt-4o-mini-tts` da OpenAI (vozes alloy/echo/onyx; ver THIRD_PARTY_NOTICES.md), já que não
 * há alguém falando no device. Áudio entregue em blocos de 100 ms, como o AudioCapture.
 * Resultados: `adb logcat -s SttDevice`.
 */
@Full
@RunWith(AndroidJUnit4::class)
class WakeWordDeviceTest {

    companion object {
        private lateinit var detector: SherpaKwsWakeWordDetector

        @JvmStatic
        @BeforeClass
        fun setUp() = runBlocking {
            val files = KwsModelStore.create(targetContext).ensureReady()
            val keywords = WakeKeywords.materialize(targetContext)
            detector = timed("SherpaKwsWakeWordDetector init") { SherpaKwsWakeWordDetector(files, keywords) }.first
        }

        @JvmStatic
        @AfterClass
        fun tearDown() {
            if (::detector.isInitialized) detector.close()
        }

        private val VOICES = listOf("alloy", "echo", "onyx")
    }

    private fun feed(audio: FloatArray, chunk: Int = AudioCapture.DEFAULT_CHUNK_SAMPLES): List<WakeWordDetection> {
        detector.reset()
        val found = mutableListOf<WakeWordDetection>()
        var pos = 0
        var worstMs = 0L
        val t0 = System.nanoTime()
        while (pos < audio.size) {
            val end = minOf(pos + chunk, audio.size)
            val c0 = System.nanoTime()
            found += detector.accept(audio.copyOfRange(pos, end))
            worstMs = maxOf(worstMs, (System.nanoTime() - c0) / 1_000_000)
            pos = end
        }
        val totalMs = (System.nanoTime() - t0) / 1_000_000
        log("KWS: ${"%.1f".format(audio.size.toFloat() / 16_000)} s de áudio em $totalMs ms (pior bloco: $worstMs ms)")
        return found
    }

    @Test
    fun detectaHeyJarvisSintetizado() {
        for (voice in VOICES) {
            val wav = readWavAsset("wake/hey_jarvis_$voice.wav")
            val detections = feed(concat(lowNoise(1f), wav, lowNoise(1.5f, seed = 7)))
            log("KWS $voice: $detections")
            assertEquals("voz $voice: esperava 1 detecção, veio $detections", 1, detections.size)
            assertEquals(WakeKeywords.HEY_JARVIS, detections[0].keyword)
            // A detecção sai logo depois da palavra (início do áudio + duração + folga).
            val endOfWordMs = 1000 + wav.size * 1000L / 16_000
            assertTrue("detecção tardia em $voice: ${detections[0].offsetMillis} ms", detections[0].offsetMillis <= endOfWordMs + 1000)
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
        assertTrue("falso positivo: $detections", detections.isEmpty())
    }

    @Test
    fun detectaDuasVezesSeparadasPeloRefratario() {
        val wav = readWavAsset("wake/hey_jarvis_alloy.wav")
        val detections = feed(concat(lowNoise(1f), wav, lowNoise(2f, seed = 2), wav, lowNoise(1f, seed = 4)))
        assertEquals("esperava 2 detecções: $detections", 2, detections.size)
    }
}
