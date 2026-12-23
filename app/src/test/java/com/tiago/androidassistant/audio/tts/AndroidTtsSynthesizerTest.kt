package com.tiago.androidassistant.audio.tts

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Locale

@OptIn(ExperimentalCoroutinesApi::class)
class AndroidTtsSynthesizerTest {

    private class FakeScheduler : TimeoutScheduler {
        private class Task(val dueAt: Long, val delayMs: Long, val task: () -> Unit) {
            var cancelled = false
        }

        private val tasks = mutableListOf<Task>()
        private var now = 0L

        val activeDelays: List<Long>
            get() = tasks.filter { !it.cancelled }.map { it.delayMs }

        override fun schedule(delayMs: Long, task: () -> Unit): ScheduledTimeout {
            val scheduled = Task(now + delayMs, delayMs, task)
            tasks += scheduled
            return ScheduledTimeout { scheduled.cancelled = true }
        }

        fun advance(ms: Long) {
            now += ms
            while (true) {
                val next = tasks.filter { !it.cancelled && it.dueAt <= now }.minByOrNull { it.dueAt } ?: break
                tasks.remove(next)
                next.task()
            }
        }
    }

    private class FakeEngine : TtsEngine {
        var callbacks: TtsProgressCallbacks? = null
        val spoken = mutableListOf<String>()
        var lastUtteranceId: String? = null
        var speakResult = 0
        var shutdowns = 0

        override fun setProgressCallbacks(callbacks: TtsProgressCallbacks) {
            this.callbacks = callbacks
        }

        override fun setLanguage(locale: Locale): Int = 0 // LANG_AVAILABLE

        override fun speak(text: String, queueMode: Int, utteranceId: String): Int {
            spoken += text
            lastUtteranceId = utteranceId
            return speakResult
        }

        override fun stop(): Int = 0

        override fun shutdown() {
            shutdowns++
        }
    }

    private class FakeFactory : TtsEngineFactory {
        val engines = mutableListOf<FakeEngine>()
        var initStatus = 0 // SUCCESS

        override fun create(onInit: (Int) -> Unit): TtsEngine {
            val engine = FakeEngine()
            engines += engine
            onInit(initStatus)
            return engine
        }
    }

    @Test
    fun `teto por frase cresce com o texto e satura no maximo`() {
        val short = TtsTimeouts.utteranceTimeoutMs("Oi.")
        val typical = TtsTimeouts.utteranceTimeoutMs("a".repeat(100))
        val long = TtsTimeouts.utteranceTimeoutMs("a".repeat(200))
        val huge = TtsTimeouts.utteranceTimeoutMs("a".repeat(2_000))
        assertEquals(TtsTimeouts.MIN_UTTERANCE_TIMEOUT_MS, short)
        assertTrue(typical > short)
        assertTrue(long > typical)
        assertEquals(TtsTimeouts.MAX_UTTERANCE_TIMEOUT_MS, huge)
    }

    @Test
    fun `sem onDone watchdog desliga motor antigo recria e proxima fala usa o novo`() = runTest {
        val factory = FakeFactory()
        val scheduler = FakeScheduler()
        val synth = AndroidTtsSynthesizer(factory, scheduler)
        val events = mutableListOf<TtsEvent>()
        val collector = launch(UnconfinedTestDispatcher(testScheduler)) {
            synth.events.collect { events += it }
        }
        try {
            assertTrue(synth.isReady.value)
            val old = factory.engines.single()

            synth.speak("Oi")
            assertEquals(listOf("Oi"), old.spoken)
            assertEquals(listOf(TtsTimeouts.utteranceTimeoutMs("Oi")), scheduler.activeDelays)
            assertTrue(synth.isSpeaking.value)

            // Serviço TTS morreu: onDone nunca chega; o watchdog estoura.
            scheduler.advance(TtsTimeouts.utteranceTimeoutMs("Oi"))
            runCurrent()

            assertFalse(synth.isSpeaking.value)
            assertEquals(2, factory.engines.size)
            assertEquals(1, old.shutdowns)
            assertTrue(events.any { it is TtsEvent.Error && it.utteranceId != null })
            assertTrue(events.contains(TtsEvent.Completed))
            assertTrue("motor novo pronto depois de recriar", synth.isReady.value)

            val newEngine = factory.engines[1]
            synth.speak("De novo")
            assertEquals(listOf("De novo"), newEngine.spoken)
            assertEquals("motor morto não recebe mais falas", listOf("Oi"), old.spoken)

            newEngine.callbacks?.onDone(newEngine.lastUtteranceId)
            assertFalse(synth.isSpeaking.value)
            assertEquals(2, factory.engines.size)
        } finally {
            collector.cancel()
            synth.release()
        }
    }

    @Test
    fun `watchdog usa prazo proporcional para frase longa`() {
        val factory = FakeFactory()
        val scheduler = FakeScheduler()
        val synth = AndroidTtsSynthesizer(factory, scheduler)
        try {
            val longText = "a".repeat(200)
            synth.speak(longText)
            val expected = TtsTimeouts.utteranceTimeoutMs(longText)
            assertEquals(expected, scheduler.activeDelays.single())
            assertTrue(expected > TtsTimeouts.utteranceTimeoutMs("Oi"))
        } finally {
            synth.release()
        }
    }

    @Test
    fun `onDone normal nao recria o motor`() {
        val factory = FakeFactory()
        val scheduler = FakeScheduler()
        val synth = AndroidTtsSynthesizer(factory, scheduler)
        try {
            val engine = factory.engines.single()
            synth.speak("Oi")
            assertTrue(synth.isSpeaking.value)
            engine.callbacks?.onDone(engine.lastUtteranceId)
            assertFalse(synth.isSpeaking.value)
            assertEquals(1, factory.engines.size)
            assertEquals(0, engine.shutdowns)
            assertTrue(scheduler.activeDelays.isEmpty())
        } finally {
            synth.release()
        }
    }

    @Test
    fun `erro do motor desliga recria e libera a fala`() {
        val factory = FakeFactory()
        val scheduler = FakeScheduler()
        val synth = AndroidTtsSynthesizer(factory, scheduler)
        try {
            val old = factory.engines.single()
            synth.speak("Oi")
            old.callbacks?.onError(old.lastUtteranceId, -1)
            assertFalse(synth.isSpeaking.value)
            assertEquals(1, old.shutdowns)
            assertEquals(2, factory.engines.size)
            assertTrue(synth.isReady.value)

            synth.speak("Depois")
            assertEquals(listOf("Depois"), factory.engines[1].spoken)
        } finally {
            synth.release()
        }
    }
}
