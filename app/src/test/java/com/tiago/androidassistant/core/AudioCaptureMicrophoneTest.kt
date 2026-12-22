package com.tiago.androidassistant.core

import com.tiago.androidassistant.audio.AudioCapture
import com.tiago.androidassistant.audio.AudioCaptureError
import com.tiago.androidassistant.audio.AudioCaptureState
import com.tiago.androidassistant.audio.AudioCaptureException
import com.tiago.androidassistant.audio.PcmSource
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.withTimeoutOrNull
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit

class AudioCaptureMicrophoneTest {

    private class FakeSource(reads: List<Any> = emptyList()) : PcmSource {
        val queue = LinkedBlockingQueue<Any>(reads)
        @Volatile
        var failStart: Exception? = null
        @Volatile
        var started = 0
        @Volatile
        var stopped = 0
        @Volatile
        var released = 0

        override fun start() {
            failStart?.let { throw it }
            started++
        }

        override fun read(buffer: ShortArray, offset: Int, length: Int): Int {
            while (true) {
                if (stopped > 0) return 0
                when (val next = queue.poll(10, TimeUnit.MILLISECONDS)) {
                    null -> continue
                    is Int -> return next
                    is ShortArray -> {
                        val n = minOf(next.size, length)
                        System.arraycopy(next, 0, buffer, offset, n)
                        return n
                    }
                }
            }
        }

        override fun stop() {
            stopped++
        }

        override fun release() {
            released++
        }
    }

    private class Harness(
        val capture: AudioCapture,
        val microphone: AudioCaptureMicrophone,
    )

    private fun harness(
        sourceFactory: () -> PcmSource,
        permission: () -> Boolean = { true },
        chunkSamples: Int = 4,
    ): Harness {
        val capture = AudioCapture(
            sourceFactory = sourceFactory,
            hasPermission = permission,
            chunkSamples = chunkSamples,
            onThreadStart = {},
            onListenerError = {},
        )
        return Harness(capture, AudioCaptureMicrophone(capture))
    }

    @Test
    fun `repassa amostras em float e para de chamar depois do stop`() = runBlocking {
        val source = FakeSource(listOf(shortArrayOf(0, 16384, -32768, 32767)))
        val h = harness({ source })
        val received = LinkedBlockingQueue<FloatArray>()
        h.microphone.start { received += it }
        val first = received.poll(2, TimeUnit.SECONDS)!!
        assertEquals(listOf(0f, 0.5f, -1f), first.take(3))
        assertTrue(first[3] > 0.999f && first[3] < 1f)
        assertTrue(h.capture.isRunning)

        h.microphone.stop()
        assertFalse(h.capture.isRunning)
        assertEquals(AudioCaptureState.Idle, h.capture.state.value)
        assertEquals(1, source.released)
        h.capture.release()
        assertNull(received.poll(150, TimeUnit.MILLISECONDS))
    }

    @Test
    fun `falha ao abrir vira MicrophoneException e permite tentar de novo`() = runBlocking {
        val bad = FakeSource().apply {
            failStart = AudioCaptureException(AudioCaptureError.START_FAILED, "microfone ocupado")
        }
        val good = FakeSource(listOf(shortArrayOf(16384, 0, 0, 0)))
        val sources = ArrayDeque(listOf(bad, good))
        val h = harness({ sources.removeFirst() })

        try {
            h.microphone.start { }
            throw AssertionError("esperava MicrophoneException")
        } catch (e: MicrophoneException) {
            assertEquals("microfone ocupado", e.message)
        }
        assertEquals(AudioCaptureError.START_FAILED, (h.capture.state.value as AudioCaptureState.Error).error)
        assertEquals(1, bad.released)

        val received = LinkedBlockingQueue<FloatArray>()
        h.microphone.start { received += it }
        assertTrue(h.capture.isRunning)
        assertEquals(0.5f, received.poll(2, TimeUnit.SECONDS)!![0])
        h.microphone.stop()
        h.capture.release()
    }

    @Test
    fun `erro de leitura com microfone aberto vira falha formatada`() = runBlocking {
        val source = FakeSource(listOf(-6))
        val h = harness({ source })
        h.microphone.start { }
        val failure = withTimeout(2_000) { h.microphone.failures.first() }
        assertTrue(failure.contains("READ_FAILED"))
        assertTrue(failure.contains("AudioRecord.read devolveu -6"))
        h.microphone.stop()
        h.capture.release()
    }

    @Test
    fun `erro com microfone fechado nao vaza para failures`() = runBlocking {
        // Sem permissão: o start falha e publica Error, mas o microfone não chegou a abrir.
        var permission = false
        val source = FakeSource(listOf(-6))
        val h = harness({ source }, permission = { permission })
        try {
            h.microphone.start { }
            throw AssertionError("esperava MicrophoneException")
        } catch (_: MicrophoneException) {
        }
        assertNull(withTimeoutOrNull(200) { h.microphone.failures.first() })

        // Abre a captura direto (microfone lógico fechado); um erro posterior não vaza.
        permission = true
        assertTrue(h.capture.start())
        withTimeout(2_000) {
            while ((h.capture.state.value as? AudioCaptureState.Error)?.error != AudioCaptureError.READ_FAILED) {
                kotlinx.coroutines.delay(5)
            }
        }
        assertNull(withTimeoutOrNull(200) { h.microphone.failures.first() })
        h.capture.release()
    }
}
