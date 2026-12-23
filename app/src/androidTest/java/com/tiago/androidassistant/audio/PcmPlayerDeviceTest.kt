package com.tiago.androidassistant.audio

import com.tiago.androidassistant.e2e.Full
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.tiago.androidassistant.audio.tts.AndroidPcmPlayer
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import kotlin.math.PI
import kotlin.math.sin

/** AudioTrack real: tocar espera o áudio sair; stop() corta na hora. */
@Full
@RunWith(AndroidJUnit4::class)
class PcmPlayerDeviceTest {

    private fun tone(ms: Int, sampleRate: Int = 24_000): ByteArray {
        val samples = sampleRate * ms / 1000
        val out = ByteArray(samples * 2)
        for (i in 0 until samples) {
            val v = (sin(2 * PI * 440 * i / sampleRate) * 1200).toInt()
            out[2 * i] = (v and 0xFF).toByte()
            out[2 * i + 1] = (v shr 8 and 0xFF).toByte()
        }
        return out
    }

    @Test
    fun playWaitsForAudioToDrain() = runBlocking {
        val player = AndroidPcmPlayer()
        val start = System.nanoTime()
        player.play(tone(600))
        player.play(tone(300))
        val elapsedMs = (System.nanoTime() - start) / 1_000_000
        player.release()
        assertTrue("tocou rápido demais: $elapsedMs ms", elapsedMs >= 800)
        assertTrue("demorou demais: $elapsedMs ms", elapsedMs < 3_000)
    }

    @Test
    fun stopInterruptsPlaybackQuickly() = runBlocking {
        val player = AndroidPcmPlayer()
        val playing = async(Dispatchers.Default) { player.play(tone(5_000)) }
        delay(300)
        val start = System.nanoTime()
        player.stop()
        playing.await()
        val elapsedMs = (System.nanoTime() - start) / 1_000_000
        player.release()
        assertTrue("stop demorou $elapsedMs ms", elapsedMs < 500)
    }
}
