package com.tiago.androidassistant.audio

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Collections
import java.util.concurrent.CountDownLatch
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit

class AudioCaptureTest {

    /** Fonte fake: entrega as leituras da fila; bloqueia quando vazia até stop(). */
    private class FakeSource(reads: List<Any> = emptyList()) : PcmSource {
        val queue = LinkedBlockingQueue<Any>(reads)
        @Volatile var started = 0
        @Volatile var stopped = 0
        @Volatile var released = 0
        var failStart: Exception? = null

        override fun start() {
            failStart?.let { throw it }
            started++
        }

        override fun read(buffer: ShortArray, offset: Int, length: Int): Int {
            while (true) {
                if (stopped > 0) return 0
                when (val next = queue.poll(10, TimeUnit.MILLISECONDS)) {
                    null -> continue
                    is Int -> return next // código de erro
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

    private val listenerErrors = Collections.synchronizedList(mutableListOf<Throwable>())

    private fun capture(source: FakeSource, chunk: Int = 4, permission: Boolean = true) = AudioCapture(
        sourceFactory = { source },
        hasPermission = { permission },
        chunkSamples = chunk,
        onThreadStart = {},
        onListenerError = { listenerErrors += it },
    )

    private fun shorts(vararg v: Int) = ShortArray(v.size) { v[it].toShort() }

    @Test
    fun `chunker junta leituras parciais em chunks exatos`() {
        val out = mutableListOf<ShortArray>()
        val chunker = PcmChunker(4)
        chunker.push(shorts(1, 2, 3), 3) { out += it }
        assertTrue(out.isEmpty())
        assertEquals(3, chunker.pendingSamples)
        chunker.push(shorts(4, 5, 6, 7, 8, 9, 10, 0, 0), 7) { out += it } // só 7 válidas
        assertEquals(2, out.size)
        assertArrayEquals(shorts(1, 2, 3, 4), out[0])
        assertArrayEquals(shorts(5, 6, 7, 8), out[1])
        assertEquals(2, chunker.pendingSamples)
        // Cada chunk é um array novo (ouvintes podem guardar).
        assertFalse(out[0] === out[1])
    }

    @Test
    fun `pcm16 vira float em -1 a 1`() {
        val f = pcm16ToFloat(shorts(0, 16384, -32768, 32767))
        assertEquals(0f, f[0])
        assertEquals(0.5f, f[1])
        assertEquals(-1f, f[2])
        assertTrue(f[3] < 1f && f[3] > 0.999f)
    }

    @Test
    fun `fan-out entrega os mesmos chunks a todos os ouvintes e isola falhas`() {
        val source = FakeSource(listOf(shorts(1, 2), shorts(3, 4, 5, 6), shorts(7, 8)))
        val cap = capture(source)
        val a = Collections.synchronizedList(mutableListOf<AudioChunk>())
        val b = Collections.synchronizedList(mutableListOf<AudioChunk>())
        // 2 chunks × 2 ouvintes válidos: espera o fan-out de cada chunk terminar de verdade
        // antes de chamar stop() (que interrompe a entrega aos ouvintes restantes).
        val done = CountDownLatch(4)
        cap.addListener { a += it; done.countDown() }
        cap.addListener { throw IllegalStateException("ouvinte quebrado") }
        cap.addListener { b += it; done.countDown() }

        try {
            assertTrue(cap.start())
            assertEquals(AudioCaptureState.Running, cap.state.value)
            assertTrue("fan-out não terminou", done.await(2, TimeUnit.SECONDS))
        } finally {
            cap.stop()
        }

        assertEquals(2, a.size)
        assertEquals(a, b) // mesmas instâncias, mesma ordem
        assertArrayEquals(shorts(1, 2, 3, 4), a[0].pcm)
        assertArrayEquals(shorts(5, 6, 7, 8), a[1].pcm)
        assertEquals(0.5f, AudioChunk(shorts(16384)).samples[0])
        assertEquals(2, listenerErrors.size)
        assertEquals(AudioCaptureState.Idle, cap.state.value)
        assertEquals(1, source.released)
    }

    @Test
    fun `sem permissao nao abre o microfone`() {
        var created = false
        val cap = AudioCapture(
            sourceFactory = { created = true; FakeSource() },
            hasPermission = { false },
            onThreadStart = {},
        )
        assertFalse(cap.start())
        assertFalse(created)
        val s = cap.state.value as AudioCaptureState.Error
        assertEquals(AudioCaptureError.PERMISSION_DENIED, s.error)
    }

    @Test
    fun `falha ao iniciar libera a fonte e publica erro`() {
        val source = FakeSource().apply {
            failStart = AudioCaptureException(AudioCaptureError.START_FAILED, "mic ocupado")
        }
        val cap = capture(source)
        assertFalse(cap.start())
        assertEquals(AudioCaptureState.Error(AudioCaptureError.START_FAILED, "mic ocupado"), cap.state.value)
        assertEquals(1, source.released)
        assertFalse(cap.isRunning)
    }

    @Test
    fun `erro de leitura encerra a captura e libera o AudioRecord`() {
        val source = FakeSource(listOf(shorts(1, 2, 3, 4), -6)) // ERROR_DEAD_OBJECT
        val cap = capture(source)
        assertTrue(cap.start())
        val deadline = System.currentTimeMillis() + 2_000
        while (cap.state.value !is AudioCaptureState.Error && System.currentTimeMillis() < deadline) Thread.sleep(5)
        val s = cap.state.value as AudioCaptureState.Error
        assertEquals(AudioCaptureError.READ_FAILED, s.error)
        cap.stop()
        assertFalse(cap.isRunning)
        assertEquals(1, source.released)
        assertTrue(cap.state.value is AudioCaptureState.Error) // stop não apaga o erro
    }

    @Test
    fun `stop dentro do ouvinte nao trava e start depois reabre`() {
        val sources = mutableListOf<FakeSource>()
        val cap = AudioCapture(
            sourceFactory = { FakeSource(listOf(shorts(1, 2, 3, 4), shorts(5, 6, 7, 8))).also { sources += it } },
            hasPermission = { true },
            chunkSamples = 4,
            onThreadStart = {},
        )
        val seen = LinkedBlockingQueue<AudioChunk>()
        val stopped = CountDownLatch(1)
        lateinit var self: AudioChunkListener
        self = AudioChunkListener {
            seen += it
            cap.stop()
            stopped.countDown()
        }
        cap.addListener(self)
        assertTrue(cap.start())
        assertTrue(stopped.await(2, TimeUnit.SECONDS))
        // Só o primeiro chunk: o stop interrompe o fan-out.
        assertArrayEquals(shorts(1, 2, 3, 4), seen.poll(1, TimeUnit.SECONDS)!!.pcm)
        assertTrue(seen.poll(100, TimeUnit.MILLISECONDS) == null)

        cap.removeListener(self)
        val again = LinkedBlockingQueue<AudioChunk>()
        cap.addListener { again += it }
        assertTrue(cap.start())
        assertArrayEquals(shorts(1, 2, 3, 4), again.poll(2, TimeUnit.SECONDS)!!.pcm)
        cap.release()
        assertEquals(2, sources.size)
        assertTrue(sources.all { it.released == 1 })
        assertEquals(AudioCaptureState.Released, cap.state.value)
    }

    @Test
    fun `start e idempotente e usa uma unica fonte`() {
        var created = 0
        val cap = AudioCapture(
            sourceFactory = { created++; FakeSource() },
            hasPermission = { true },
            onThreadStart = {},
        )
        assertTrue(cap.start())
        assertTrue(cap.start())
        assertEquals(1, created)
        cap.release()
    }
}
