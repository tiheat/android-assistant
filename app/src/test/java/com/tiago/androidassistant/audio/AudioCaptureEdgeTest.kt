package com.tiago.androidassistant.audio

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit

class AudioCaptureEdgeTest {

    private class FakeSource(reads: List<Any> = emptyList()) : PcmSource {
        val queue = LinkedBlockingQueue<Any>(reads)
        @Volatile
        var stopped = 0
        @Volatile
        var released = 0

        override fun start() = Unit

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

    private fun capture(source: FakeSource, chunk: Int = 4) = AudioCapture(
        sourceFactory = { source },
        hasPermission = { true },
        chunkSamples = chunk,
        onThreadStart = {},
        onListenerError = {},
    )

    @Test
    fun `release para a captura remove ouvintes e impede novo start`() {
        val source = FakeSource(listOf(shortArrayOf(1, 2, 3, 4)))
        val cap = capture(source)
        val seen = LinkedBlockingQueue<AudioChunk>()
        val listener = AudioChunkListener { seen += it }
        cap.addListener(listener)
        assertTrue(cap.start())
        assertTrue(seen.poll(2, TimeUnit.SECONDS) != null)

        cap.release()
        assertEquals(AudioCaptureState.Released, cap.state.value)
        assertEquals(1, source.released)

        try {
            cap.start()
            throw AssertionError("esperava IllegalStateException")
        } catch (e: IllegalStateException) {
            assertTrue(e.message!!.contains("liberado"))
        }

        // Depois do release os ouvintes não recebem mais nada.
        assertEquals(null, seen.poll(100, TimeUnit.MILLISECONDS))
    }

    @Test
    fun `read que lanca excecao vira READ_FAILED com mensagem`() {
        val source = object : PcmSource {
            override fun start() = Unit
            override fun read(buffer: ShortArray, offset: Int, length: Int): Int {
                throw IllegalStateException("revoked")
            }
            override fun stop() = Unit
            override fun release() = Unit
        }
        val cap = AudioCapture(
            sourceFactory = { source },
            hasPermission = { true },
            chunkSamples = 4,
            onThreadStart = {},
            onListenerError = {},
        )
        assertTrue(cap.start())
        val deadline = System.currentTimeMillis() + 2_000
        while (cap.state.value !is AudioCaptureState.Error && System.currentTimeMillis() < deadline) {
            Thread.sleep(5)
        }
        val state = cap.state.value as AudioCaptureState.Error
        assertEquals(AudioCaptureError.READ_FAILED, state.error)
        assertTrue(state.message.contains("revoked"))
        assertFalse(cap.isRunning)
    }

    @Test
    fun `start depois de erro de leitura reabre com nova fonte`() {
        val bad = FakeSource(listOf(-3))
        val good = FakeSource(listOf(shortArrayOf(9, 8, 7, 6)))
        val sources = ArrayDeque(listOf(bad, good))
        val cap = AudioCapture(
            sourceFactory = { sources.removeFirst() },
            hasPermission = { true },
            chunkSamples = 4,
            onThreadStart = {},
            onListenerError = {},
        )
        val seen = LinkedBlockingQueue<AudioChunk>()
        cap.addListener { seen += it }

        assertTrue(cap.start())
        val deadline = System.currentTimeMillis() + 2_000
        while (cap.state.value !is AudioCaptureState.Error && System.currentTimeMillis() < deadline) {
            Thread.sleep(5)
        }
        assertTrue(cap.state.value is AudioCaptureState.Error)

        assertTrue(cap.start())
        assertEquals(AudioCaptureState.Running, cap.state.value)
        assertArrayEquals(shortArrayOf(9, 8, 7, 6), seen.poll(2, TimeUnit.SECONDS)!!.pcm)
        cap.release()
        assertEquals(1, bad.released)
        assertEquals(1, good.released)
    }

    @Test
    fun `pcmChunker aceita zero limpa pendente e rejeita tamanho invalido`() {
        val chunker = PcmChunker(4)
        val out = mutableListOf<ShortArray>()
        chunker.push(shortArrayOf(1, 2, 3), 3) { out += it }
        assertEquals(3, chunker.pendingSamples)
        chunker.push(shortArrayOf(1, 2, 3), 0) { out += it }
        assertEquals(3, chunker.pendingSamples)
        chunker.clear()
        assertEquals(0, chunker.pendingSamples)
        chunker.push(shortArrayOf(5, 6, 7, 8), 4) { out += it }
        assertArrayEquals(shortArrayOf(5, 6, 7, 8), out.single())

        try {
            chunker.push(shortArrayOf(1), 2) { }
            throw AssertionError("esperava IllegalArgumentException")
        } catch (_: IllegalArgumentException) {
        }
    }
}
