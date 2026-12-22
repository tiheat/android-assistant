package com.tiago.androidassistant.audio.tts

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class StreamingTtsTest {

    private class FakeSpeechSynthesizer : SpeechSynthesizer {
        private val _events = MutableSharedFlow<TtsEvent>(extraBufferCapacity = 16)
        override val events: Flow<TtsEvent> = _events

        private val _isReady = MutableStateFlow(true)
        override val isReady: StateFlow<Boolean> = _isReady

        private val _isSpeaking = MutableStateFlow(false)
        override val isSpeaking: StateFlow<Boolean> = _isSpeaking

        val spoken = mutableListOf<String>()
        var stopCalls = 0

        override fun speak(text: String) {
            spoken.add(text)
            _isSpeaking.value = true
        }

        override fun stop() {
            stopCalls++
            _isSpeaking.value = false
        }

        override fun release() {
            stop()
        }

        fun completeSpeaking() {
            _isSpeaking.value = false
        }
    }

    @Test
    fun `speaks sentence by sentence while stream is still open and completes when drained`() = runTest {
        val fake = FakeSpeechSynthesizer()
        val streaming = StreamingTts(fake, scope = this)
        val deltas = Channel<String>(Channel.UNLIMITED)

        val job = streaming.speak(deltas.receiveAsFlow())
        runCurrent()
        assertEquals(StreamingTtsState.Speaking, streaming.state.value)

        deltas.send("Olá")
        runCurrent()
        assertTrue(fake.spoken.isEmpty())

        deltas.send(".")
        runCurrent()
        assertEquals(listOf("Olá."), fake.spoken)

        deltas.send(" Tudo bem")
        runCurrent()
        assertEquals(listOf("Olá."), fake.spoken)

        deltas.send("?")
        runCurrent()
        assertEquals(listOf("Olá.", "Tudo bem?"), fake.spoken)
        assertFalse(job.isCompleted)

        fake.completeSpeaking()
        runCurrent()
        assertFalse(job.isCompleted)

        deltas.close()
        advanceUntilIdle()
        assertEquals(StreamingTtsState.Completed, streaming.state.value)
        assertTrue(job.isCompleted)
        assertEquals(0, fake.stopCalls)
    }

    @Test
    fun `flush speaks remaining text when stream ends and waits for synthesizer`() = runTest {
        val fake = FakeSpeechSynthesizer()
        val streaming = StreamingTts(fake, scope = this)

        val job = streaming.speak(flowOf("Primeira frase.", " Resto sem ponto"))
        advanceUntilIdle()

        assertEquals(listOf("Primeira frase.", "Resto sem ponto"), fake.spoken)
        assertEquals(StreamingTtsState.Speaking, streaming.state.value)
        assertFalse(job.isCompleted)

        fake.completeSpeaking()
        advanceUntilIdle()
        assertEquals(StreamingTtsState.Completed, streaming.state.value)
        assertTrue(job.isCompleted)
    }

    @Test
    fun `stop interrupts stream and synthesizer and sets Stopped`() = runTest {
        val fake = FakeSpeechSynthesizer()
        val streaming = StreamingTts(fake, scope = this)
        var streamCancelled = false
        val stream = flow {
            emit("Olá.")
            try {
                awaitCancellation()
            } finally {
                streamCancelled = true
            }
        }

        val job = streaming.speak(stream)
        runCurrent()
        assertEquals(listOf("Olá."), fake.spoken)
        assertTrue(fake.isSpeaking.value)

        streaming.stop()
        advanceUntilIdle()

        assertTrue(streamCancelled)
        assertEquals(StreamingTtsState.Stopped, streaming.state.value)
        assertFalse(fake.isSpeaking.value)
        assertEquals(1, fake.stopCalls)
        assertTrue(job.isCompleted)
    }

    @Test
    fun `cancelling returned job stops stream and synthesizer`() = runTest {
        val fake = FakeSpeechSynthesizer()
        val streaming = StreamingTts(fake, scope = this)
        var streamCancelled = false
        val stream = flow {
            emit("Oi!")
            try {
                awaitCancellation()
            } finally {
                streamCancelled = true
            }
        }

        val job = streaming.speak(stream)
        runCurrent()
        assertEquals(listOf("Oi!"), fake.spoken)

        job.cancel()
        advanceUntilIdle()

        assertTrue(streamCancelled)
        assertEquals(StreamingTtsState.Stopped, streaming.state.value)
        assertFalse(fake.isSpeaking.value)
        assertEquals(1, fake.stopCalls)
        assertTrue(job.isCompleted)
    }

    @Test
    fun `new speak interrupts previous speech`() = runTest {
        val fake = FakeSpeechSynthesizer()
        val streaming = StreamingTts(fake, scope = this)
        val firstStream = flow {
            emit("Primeira.")
            awaitCancellation()
        }

        val firstJob = streaming.speak(firstStream)
        runCurrent()
        assertEquals(listOf("Primeira."), fake.spoken)

        val secondJob = streaming.speak(flowOf("Segunda."))
        advanceUntilIdle()

        assertEquals(listOf("Primeira.", "Segunda."), fake.spoken)
        assertEquals(StreamingTtsState.Speaking, streaming.state.value)
        assertTrue(firstJob.isCompleted)
        assertFalse(secondJob.isCompleted)

        fake.completeSpeaking()
        advanceUntilIdle()
        assertEquals(StreamingTtsState.Completed, streaming.state.value)
        assertTrue(secondJob.isCompleted)
    }

    @Test
    fun `sanitizes markdown and emojis before enqueueing each sentence`() = runTest {
        val fake = FakeSpeechSynthesizer()
        val streaming = StreamingTts(fake, scope = this)
        val deltas = Channel<String>(Channel.UNLIMITED)

        val job = streaming.speak(deltas.receiveAsFlow())
        runCurrent()

        deltas.send("**Olá")
        deltas.send("** 😊!")
        runCurrent()
        assertEquals(listOf("Olá!"), fake.spoken)

        deltas.send(" Use `")
        deltas.send("código`.")
        runCurrent()
        assertEquals(listOf("Olá!", "Use código."), fake.spoken)

        deltas.send(" Veja [aqui](https://exemplo.com) 👍")
        runCurrent()
        assertEquals(listOf("Olá!", "Use código."), fake.spoken)
        deltas.send("!")
        runCurrent()
        assertEquals(listOf("Olá!", "Use código.", "Veja aqui!"), fake.spoken)

        deltas.close()
        fake.completeSpeaking()
        advanceUntilIdle()
        assertEquals(StreamingTtsState.Completed, streaming.state.value)
        assertTrue(job.isCompleted)
    }

    @Test
    fun `skips chunks that become empty after sanitization and still speaks the rest`() = runTest {
        val fake = FakeSpeechSynthesizer()
        val streaming = StreamingTts(fake, scope = this)

        val job = streaming.speak(flowOf("😊! ", "**Olá** mundo."))
        advanceUntilIdle()

        assertEquals(listOf("Olá mundo."), fake.spoken)
        assertEquals(StreamingTtsState.Speaking, streaming.state.value)

        fake.completeSpeaking()
        advanceUntilIdle()
        assertEquals(StreamingTtsState.Completed, streaming.state.value)
        assertTrue(job.isCompleted)
    }

    @Test
    fun `only emojis and decoration completes without speaking`() = runTest {
        val fake = FakeSpeechSynthesizer()
        val streaming = StreamingTts(fake, scope = this)

        val job = streaming.speak(flowOf("😊", " ✨ **", "` `"))
        advanceUntilIdle()

        assertTrue(fake.spoken.isEmpty())
        assertEquals(StreamingTtsState.Completed, streaming.state.value)
        assertTrue(job.isCompleted)
        assertEquals(0, fake.stopCalls)
    }

    @Test
    fun `empty stream completes without speaking`() = runTest {
        val fake = FakeSpeechSynthesizer()
        val streaming = StreamingTts(fake, scope = this)

        val job = streaming.speak(flowOf("", "   ", "\n"))
        advanceUntilIdle()

        assertTrue(fake.spoken.isEmpty())
        assertEquals(StreamingTtsState.Completed, streaming.state.value)
        assertTrue(job.isCompleted)
        assertEquals(0, fake.stopCalls)
    }
}
