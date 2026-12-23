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
        val utteranceIds = mutableListOf<String>()
        val lastUtteranceId: String? get() = utteranceIds.lastOrNull()
        var speakResult = 0
        var shutdowns = 0

        override fun setProgressCallbacks(callbacks: TtsProgressCallbacks) {
            this.callbacks = callbacks
        }

        override fun setLanguage(locale: Locale): Int = 0 // LANG_AVAILABLE

        override fun speak(text: String, queueMode: Int, utteranceId: String): Int {
            spoken += text
            utteranceIds += utteranceId
            return speakResult
        }

        override fun stop(): Int = 0

        override fun shutdown() {
            shutdowns++
        }
    }

    private class FakeFactory : TtsEngineFactory {
        val engines = mutableListOf<FakeEngine>()
        private val queuedInitStatuses = ArrayDeque<Int>()
        var initStatus = 0 // SUCCESS

        fun enqueueInitStatus(status: Int) {
            queuedInitStatuses.addLast(status)
        }

        override fun create(onInit: (Int) -> Unit): TtsEngine {
            val engine = FakeEngine()
            engines += engine
            onInit(queuedInitStatuses.removeFirstOrNull() ?: initStatus)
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
    fun `frase longa e dividida em trechos limitados e cada trecho entra na fila`() {
        val policy = TtsTimeoutPolicy(maxUtteranceChars = 40)
        val text = "Primeira parte da frase bem comprida para dividir em varios trechos falaveis."
        val chunks = policy.splitForSpeech(text)
        assertTrue("deve dividir em mais de um trecho: $chunks", chunks.size > 1)
        assertTrue(chunks.all { it.length <= policy.maxUtteranceChars })
        assertEquals(text.replace(" ", ""), chunks.joinToString("").replace(" ", ""))

        val factory = FakeFactory()
        val scheduler = FakeScheduler()
        val synth = AndroidTtsSynthesizer(factory, scheduler, policy)
        try {
            synth.speak(text)
            val engine = factory.engines.single()
            assertEquals(chunks, engine.spoken)
            // Watchdog só para a cabeça (primeiro trecho); os demais entram na fila.
            assertEquals(listOf(policy.utteranceTimeoutMs(chunks.first())), scheduler.activeDelays)
        } finally {
            synth.release()
        }
    }

    @Test
    fun `adicionar segunda frase nao reinicia o watchdog da cabeca`() {
        val factory = FakeFactory()
        val scheduler = FakeScheduler()
        val synth = AndroidTtsSynthesizer(factory, scheduler)
        try {
            synth.speak("Primeira frase.")
            val firstTimeout = TtsTimeouts.utteranceTimeoutMs("Primeira frase.")
            assertEquals(listOf(firstTimeout), scheduler.activeDelays)

            scheduler.advance(5_000)
            synth.speak("Segunda frase bem maior para nao reiniciar o timer da primeira.")

            // Continua só o prazo original da cabeça (não foi cancelado/rearmado).
            assertEquals(listOf(firstTimeout), scheduler.activeDelays)
            scheduler.advance(firstTimeout - 5_000 - 1)
            assertEquals(1, factory.engines.size)
            scheduler.advance(2) // passou o prazo original da 1ª frase
            assertEquals(2, factory.engines.size)
            assertEquals(1, factory.engines[0].shutdowns)
            assertFalse(synth.isSpeaking.value)
        } finally {
            synth.release()
        }
    }

    @Test
    fun `watchdog passa para a segunda frase depois do onDone da primeira`() {
        val factory = FakeFactory()
        val scheduler = FakeScheduler()
        val synth = AndroidTtsSynthesizer(factory, scheduler)
        try {
            synth.speak("Primeira.")
            synth.speak("Segunda.")
            val engine = factory.engines.single()
            val firstId = engine.utteranceIds[0]
            val secondId = engine.utteranceIds[1]
            engine.callbacks?.onDone(firstId)
            val secondTimeout = TtsTimeouts.utteranceTimeoutMs("Segunda.")
            assertEquals(listOf(secondTimeout), scheduler.activeDelays)
            scheduler.advance(secondTimeout)
            assertTrue(engine.callbacks != null)
            assertEquals(2, factory.engines.size) // segunda estourou e recriou o motor
            assertTrue(synth.isSpeaking.value.not())
            assertTrue(engine.utteranceIds.contains(secondId))
        } finally {
            synth.release()
        }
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
    fun `onRangeStart renova watchdog e fala lenta completa sem recriar motor`() {
        val factory = FakeFactory()
        val scheduler = FakeScheduler()
        val synth = AndroidTtsSynthesizer(factory, scheduler)
        try {
            val text = "Uma frase que o TTS fala devagar."
            val timeout = TtsTimeouts.utteranceTimeoutMs(text)
            synth.speak(text)
            val engine = factory.engines.single()

            scheduler.advance(timeout - 1_000)
            engine.callbacks?.onRangeStart(engine.lastUtteranceId, 0, 4, 0)
            scheduler.advance(2_000) // passou do prazo original, mas o watchdog foi renovado
            assertTrue(synth.isSpeaking.value)
            assertEquals(1, factory.engines.size)

            scheduler.advance(timeout - 3_000)
            engine.callbacks?.onRangeStart(engine.lastUtteranceId, 4, 8, 10)
            scheduler.advance(timeout - 1_000)
            engine.callbacks?.onDone(engine.lastUtteranceId)

            assertFalse(synth.isSpeaking.value)
            assertEquals(1, factory.engines.size)
            assertEquals(0, engine.shutdowns)
        } finally {
            synth.release()
        }
    }

    @Test
    fun `falha de init desliga motor e proxima fala tenta de novo`() {
        val factory = FakeFactory().apply { enqueueInitStatus(-1) } // ERROR
        val scheduler = FakeScheduler()
        val synth = AndroidTtsSynthesizer(factory, scheduler)
        try {
            assertFalse(synth.isReady.value)
            assertEquals(1, factory.engines.size)
            assertEquals(1, factory.engines[0].shutdowns)
            assertFalse(synth.isSpeaking.value)

            synth.speak("Olá de novo")
            assertEquals(2, factory.engines.size)
            assertTrue(synth.isReady.value)
            assertEquals(listOf("Olá de novo"), factory.engines[1].spoken)
            assertTrue(synth.isSpeaking.value)
        } finally {
            synth.release()
        }
    }

    @Test
    fun `callbacks do motor antigo nao derrubam o motor novo`() {
        val factory = FakeFactory()
        val scheduler = FakeScheduler()
        val synth = AndroidTtsSynthesizer(factory, scheduler)
        try {
            synth.speak("Oi")
            val old = factory.engines.single()
            scheduler.advance(TtsTimeouts.utteranceTimeoutMs("Oi"))
            assertEquals(2, factory.engines.size)
            val newEngine = factory.engines[1]

            old.callbacks?.onError(null, -1)
            assertTrue(synth.isReady.value)
            assertEquals(2, factory.engines.size)
            assertEquals(0, newEngine.shutdowns)
            synth.speak("Ainda vivo")
            assertEquals(listOf("Ainda vivo"), newEngine.spoken)
        } finally {
            synth.release()
        }
    }

    @Test
    fun `stop e release cancelam watchdog sem recriar motor`() {
        val factory = FakeFactory()
        val scheduler = FakeScheduler()
        val synth = AndroidTtsSynthesizer(factory, scheduler)
        val timeout = TtsTimeouts.utteranceTimeoutMs("Oi")
        try {
            synth.speak("Oi")
            synth.stop()
            assertTrue(scheduler.activeDelays.isEmpty())
            scheduler.advance(timeout + 1)
            assertEquals(1, factory.engines.size)
            assertEquals(0, factory.engines[0].shutdowns)
            assertFalse(synth.isSpeaking.value)

            synth.speak("De novo")
            assertEquals(listOf(timeout), scheduler.activeDelays)
            synth.release()
            assertTrue(scheduler.activeDelays.isEmpty())
            scheduler.advance(timeout + 1)
            assertEquals(1, factory.engines.size)
            assertEquals(1, factory.engines[0].shutdowns)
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
