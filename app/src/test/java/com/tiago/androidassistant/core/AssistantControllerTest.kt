package com.tiago.androidassistant.core

import com.tiago.androidassistant.audio.stt.SpeechRecognizer
import com.tiago.androidassistant.audio.tts.SpeechSynthesizer
import com.tiago.androidassistant.audio.tts.TtsEvent
import com.tiago.androidassistant.audio.vad.VadEngine
import com.tiago.androidassistant.audio.vad.VadSegment
import com.tiago.androidassistant.audio.vad.VoiceActivityDetector
import com.tiago.androidassistant.audio.wake.WakeWordDetection
import com.tiago.androidassistant.audio.wake.WakeWordDetector
import com.tiago.androidassistant.data.AppSettings
import com.tiago.androidassistant.llm.ChatChunk
import com.tiago.androidassistant.llm.ChatClient
import com.tiago.androidassistant.llm.ChatMessage
import com.tiago.androidassistant.llm.LlmConfig
import com.tiago.androidassistant.llm.LlmException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs

@OptIn(ExperimentalCoroutinesApi::class)
class AssistantControllerTest {

    // ------------------------------------------------------------ fakes

    private class FakeMicrophone : Microphone {
        val failureFlow = MutableSharedFlow<String>(extraBufferCapacity = 4)
        override val failures: Flow<String> = failureFlow
        private var sink: ((FloatArray) -> Unit)? = null
        var starts = 0
        var failNextStart: String? = null
        val isOpen: Boolean get() = sink != null

        override fun start(onSamples: (FloatArray) -> Unit) {
            failNextStart?.let {
                failNextStart = null
                throw MicrophoneException(it)
            }
            starts++
            sink = onSamples
        }

        override fun stop() {
            sink = null
        }

        fun emit(samples: FloatArray, times: Int = 1) = repeat(times) { sink?.invoke(samples) }
    }

    /** Dispara quando o bloco contém [WAKE_LEVEL]. */
    private class FakeWake : WakeWordDetector {
        private val flow = MutableSharedFlow<WakeWordDetection>(extraBufferCapacity = 4)
        override val detections: SharedFlow<WakeWordDetection> = flow
        var processed = 0L
        var resets = 0
        var closed = false

        override fun accept(samples: FloatArray): List<WakeWordDetection> {
            processed += samples.size
            return if (samples.any { it == WAKE_LEVEL }) listOf(WakeWordDetection("HEY_JARVIS", processed)) else emptyList()
        }

        override fun reset() {
            resets++
            processed = 0
        }

        override fun close() {
            closed = true
        }
    }

    /** Janela com amplitude > 0,1 é fala; 3 janelas de silêncio fecham o segmento. */
    private class FakeVadEngine : VadEngine {
        private val buffer = ArrayList<Float>()
        private val segments = ArrayDeque<VadSegment>()
        private var active = false
        private var silent = 0
        var closed = false

        override fun acceptWaveform(samples: FloatArray) {
            val speech = samples.any { abs(it) > 0.1f }
            if (speech) {
                active = true
                silent = 0
                samples.forEach(buffer::add)
            } else if (active) {
                silent++
                if (silent >= 3) close(segment = true)
            }
        }

        private fun close(segment: Boolean) {
            if (segment) segments.addLast(VadSegment(0, buffer.toFloatArray()))
            buffer.clear()
            active = false
            silent = 0
        }

        override fun isSpeechDetected() = active
        override fun pollSegment(): VadSegment? = segments.removeFirstOrNull()
        override fun flush() {
            if (active) close(segment = true)
        }

        override fun reset() {
            segments.clear()
            close(segment = false)
        }

        override fun close() {
            closed = true
        }
    }

    private class FakeRecognizer : SpeechRecognizer {
        var result = "que horas são"
        var gate: CompletableDeferred<Unit>? = null
        val inputs = mutableListOf<FloatArray>()
        var closed = false

        override suspend fun transcribe(samples: FloatArray, sampleRate: Int): String {
            inputs += samples
            gate?.await()
            return result
        }

        override fun close() {
            closed = true
        }
    }

    private class FakeChat : ChatClient {
        val requests = mutableListOf<Pair<LlmConfig, List<ChatMessage>>>()
        var cancelled = false
        var reply: (List<ChatMessage>) -> Flow<ChatChunk> = {
            flow {
                emit(ChatChunk("São dez horas. "))
                emit(ChatChunk("Algo mais?"))
            }
        }

        override fun streamChat(config: LlmConfig, messages: List<ChatMessage>): Flow<ChatChunk> {
            requests += config to messages
            return reply(messages)
        }
    }

    private class FakeSynth : SpeechSynthesizer {
        private val _events = MutableSharedFlow<TtsEvent>(extraBufferCapacity = 16)
        override val events: Flow<TtsEvent> = _events
        override val isReady: StateFlow<Boolean> = MutableStateFlow(true)
        private val speaking = MutableStateFlow(false)
        override val isSpeaking: StateFlow<Boolean> = speaking

        /** `true`: cada fala termina na hora (não passa por Speaking). */
        var autoFinish = false
        var unavailable = false
        val spoken = mutableListOf<String>()
        var stopCalls = 0

        override fun speak(text: String) {
            if (unavailable) {
                _events.tryEmit(TtsEvent.Error("TTS indisponível"))
                return
            }
            spoken += text
            if (!autoFinish) speaking.value = true
        }

        fun finish() {
            speaking.value = false
            _events.tryEmit(TtsEvent.Completed)
        }

        override fun stop() {
            stopCalls++
            speaking.value = false
        }

        override fun release() = stop()
    }

    private class FakeFocus : AudioFocus {
        var held = false
        var acquires = 0
        override fun acquire(onLost: () -> Unit) {
            held = true
            acquires++
        }

        override fun release() {
            held = false
        }
    }

    private inner class Harness(scope: TestScope, config: AssistantConfig = AssistantConfig()) {
        val mic = FakeMicrophone()
        val wake = FakeWake()
        val vadEngine = FakeVadEngine()
        val recognizer = FakeRecognizer()
        val chat = FakeChat()
        val synth = FakeSynth()
        val focus = FakeFocus()
        var settings = AppSettings(baseUrl = "http://llm.local", model = "modelo", systemPrompt = "Seja breve.")
        var loadFailure: Exception? = null
        var loadGate: CompletableDeferred<Unit>? = null
        var loads = 0
        var sessionEnds = 0
        var cues = 0

        val controller = AssistantController(
            scope = scope.backgroundScope,
            engineLoader = VoiceEngineLoader { onProgress ->
                loads++
                onProgress(0.5f)
                loadGate?.await()
                loadFailure?.let { throw it }
                VoiceEngines(wake, VoiceActivityDetector(vadEngine), recognizer)
            },
            microphone = mic,
            chatClient = chat,
            synthesizer = synth,
            settings = { settings },
            audioFocus = focus,
            wakeCue = { cues++ },
            config = config,
        )

        fun start() = controller.start(onSessionEnd = { sessionEnds++ })

        val state: AssistantState get() = controller.state.value

        /** Wake word + comando falado + silêncio (fim de fala). */
        fun speakCommand() {
            mic.emit(WAKE)
            mic.emit(SPEECH, times = 3)
            mic.emit(SILENCE, times = 2)
        }
    }

    // ------------------------------------------------------------ testes

    @Test
    fun `fluxo feliz - wake, comando, LLM, fala e volta a escutar`() = runTest {
        val h = Harness(this)
        h.start()
        runCurrent()
        assertEquals(AssistantState.Listening, h.state)
        assertTrue(h.mic.isOpen)
        assertEquals(1, h.loads)

        h.mic.emit(WAKE)
        runCurrent()
        assertEquals(AssistantState.Capturing(speechDetected = false), h.state)
        assertTrue(h.mic.isOpen) // o mesmo microfone segue para o VAD
        assertEquals(1, h.cues)
        assertTrue(h.focus.held)

        h.mic.emit(SPEECH, times = 3)
        runCurrent()
        assertEquals(AssistantState.Capturing(speechDetected = true), h.state)

        h.mic.emit(SILENCE, times = 2)
        runCurrent()
        assertFalse("microfone solto durante a resposta", h.mic.isOpen)
        assertEquals(AssistantState.Speaking, h.state)
        assertEquals(1, h.recognizer.inputs.size)
        assertTrue(h.recognizer.inputs[0].isNotEmpty())

        val (config, request) = h.chat.requests.single()
        assertEquals("Seja breve.", config.systemPrompt)
        assertEquals("modelo", config.model)
        assertEquals(listOf(ChatMessage("user", "que horas são")), request)
        assertEquals(listOf("São dez horas.", "Algo mais?"), h.synth.spoken)

        h.synth.finish()
        runCurrent()
        assertFalse(h.mic.isOpen)
        advanceTimeBy(AssistantConfig().reopenMicDelayMs + 1)
        runCurrent()
        assertEquals(AssistantState.Listening, h.state)
        assertTrue(h.mic.isOpen)
        assertEquals(2, h.mic.starts)
        assertFalse(h.focus.held)
        assertNull(h.controller.notice.value)

        val messages = h.controller.messages.value
        assertEquals(listOf(MessageRole.USER, MessageRole.ASSISTANT), messages.map { it.role })
        assertEquals("que horas são", messages[0].text)
        assertEquals("São dez horas. Algo mais?", messages[1].text)
        assertEquals(MessageStatus.DONE, messages[1].status)

        // Segunda interação leva a primeira como contexto.
        h.recognizer.result = "e amanhã?"
        h.speakCommand()
        runCurrent()
        assertEquals(
            listOf(
                ChatMessage("user", "que horas são"),
                ChatMessage("assistant", "São dez horas. Algo mais?"),
                ChatMessage("user", "e amanhã?"),
            ),
            h.chat.requests[1].second,
        )
    }

    @Test
    fun `transcricao vazia avisa e volta a escutar sem chamar o LLM`() = runTest {
        val h = Harness(this)
        h.recognizer.result = ""
        h.start()
        runCurrent()
        h.speakCommand()
        runCurrent()
        assertEquals(AssistantController.NOTICE_EMPTY_TRANSCRIPT, h.controller.notice.value)
        assertTrue(h.chat.requests.isEmpty())
        assertTrue(h.controller.messages.value.isEmpty())

        advanceTimeBy(AssistantConfig().reopenMicDelayMs + 1)
        runCurrent()
        assertEquals(AssistantState.Listening, h.state)
        assertTrue(h.mic.isOpen)
    }

    @Test
    fun `sem fala depois da wake word expira e volta a escutar`() = runTest {
        val h = Harness(this)
        h.start()
        runCurrent()
        h.mic.emit(WAKE)
        h.mic.emit(SILENCE, times = 59)
        runCurrent()
        assertTrue(h.state is AssistantState.Capturing)

        h.mic.emit(SILENCE) // 6 s
        runCurrent()
        assertEquals(AssistantController.NOTICE_NO_SPEECH, h.controller.notice.value)
        assertTrue(h.recognizer.inputs.isEmpty())
        advanceTimeBy(AssistantConfig().reopenMicDelayMs + 1)
        runCurrent()
        assertEquals(AssistantState.Listening, h.state)
    }

    @Test
    fun `erro do LLM avisa, descarta a resposta vazia e volta a escutar`() = runTest {
        val h = Harness(this)
        h.chat.reply = { flow { throw LlmException.Http(500, "boom") } }
        h.start()
        runCurrent()
        h.speakCommand()
        runCurrent()

        assertEquals("Erro do LLM: HTTP 500: boom", h.controller.notice.value)
        assertEquals(listOf(MessageRole.USER), h.controller.messages.value.map { it.role })
        advanceTimeBy(AssistantConfig().reopenMicDelayMs + 1)
        runCurrent()
        assertEquals(AssistantState.Listening, h.state)

        // A troca que falhou não entra no contexto.
        h.chat.reply = { flow { emit(ChatChunk("ok")) } }
        h.synth.autoFinish = true
        h.speakCommand()
        runCurrent()
        assertEquals(listOf(ChatMessage("user", "que horas são")), h.chat.requests[1].second)
    }

    @Test
    fun `erro do LLM no meio da resposta mantem o parcial como falho`() = runTest {
        val h = Harness(this)
        h.chat.reply = {
            flow {
                emit(ChatChunk("Começo da resposta. "))
                throw LlmException.Network(java.io.IOException("socket fechado"))
            }
        }
        h.start()
        runCurrent()
        h.speakCommand()
        runCurrent()

        val reply = h.controller.messages.value.last()
        assertEquals(MessageStatus.FAILED, reply.status)
        assertEquals("Começo da resposta. ", reply.text)
        assertTrue(h.controller.notice.value!!.startsWith("Erro do LLM: Falha de rede"))
        assertTrue(h.synth.stopCalls > 0)
        advanceTimeBy(AssistantConfig().reopenMicDelayMs + 1)
        runCurrent()
        assertEquals(AssistantState.Listening, h.state)
    }

    @Test
    fun `sem configuracao do LLM avisa e volta a escutar`() = runTest {
        val h = Harness(this)
        h.settings = AppSettings()
        h.start()
        runCurrent()
        h.speakCommand()
        runCurrent()
        assertEquals(AssistantController.NOTICE_NOT_CONFIGURED, h.controller.notice.value)
        assertTrue(h.chat.requests.isEmpty())
        assertEquals("que horas são", h.controller.messages.value.single().text)
        advanceTimeBy(AssistantConfig().reopenMicDelayMs + 1)
        runCurrent()
        assertEquals(AssistantState.Listening, h.state)
    }

    @Test
    fun `cancelar durante Thinking interrompe o LLM e volta a escutar`() = runTest {
        val h = Harness(this)
        h.chat.reply = {
            flow<ChatChunk> {
                try {
                    awaitCancellation()
                } finally {
                    h.chat.cancelled = true
                }
            }
        }
        h.start()
        runCurrent()
        h.speakCommand()
        runCurrent()
        assertEquals(AssistantState.Thinking, h.state)

        h.controller.cancelTurn()
        runCurrent()
        assertTrue(h.chat.cancelled)
        advanceTimeBy(AssistantConfig().reopenMicDelayMs + 1)
        runCurrent()
        assertEquals(AssistantState.Listening, h.state)
        assertTrue(h.mic.isOpen)
        assertEquals(listOf(MessageRole.USER), h.controller.messages.value.map { it.role })
    }

    @Test
    fun `cancelar durante a transcricao volta a escutar`() = runTest {
        val h = Harness(this)
        h.recognizer.gate = CompletableDeferred()
        h.start()
        runCurrent()
        h.speakCommand()
        runCurrent()
        assertEquals(AssistantState.Transcribing, h.state)

        h.controller.cancelTurn()
        runCurrent()
        advanceTimeBy(AssistantConfig().reopenMicDelayMs + 1)
        runCurrent()
        assertEquals(AssistantState.Listening, h.state)
        assertTrue(h.chat.requests.isEmpty())
    }

    @Test
    fun `cancelar durante Speaking para o TTS, guarda a resposta e volta a escutar`() = runTest {
        val h = Harness(this)
        h.start()
        runCurrent()
        h.speakCommand()
        runCurrent()
        assertEquals(AssistantState.Speaking, h.state)

        val stopsBefore = h.synth.stopCalls
        h.controller.cancelTurn()
        runCurrent()
        assertTrue(h.synth.stopCalls > stopsBefore)
        assertFalse(h.synth.isSpeaking.value)
        advanceTimeBy(AssistantConfig().reopenMicDelayMs + 1)
        runCurrent()
        assertEquals(AssistantState.Listening, h.state)

        // O texto já tinha chegado inteiro: fica na tela e no contexto.
        assertEquals(MessageStatus.DONE, h.controller.messages.value.last().status)
        h.synth.autoFinish = true
        h.speakCommand()
        runCurrent()
        assertEquals(3, h.chat.requests[1].second.size)
    }

    @Test
    fun `parar durante a fala encerra a sessao`() = runTest {
        val h = Harness(this)
        h.start()
        runCurrent()
        h.speakCommand()
        runCurrent()
        assertEquals(AssistantState.Speaking, h.state)

        h.controller.stop()
        runCurrent()
        assertEquals(AssistantState.Stopped, h.state)
        assertFalse(h.synth.isSpeaking.value)
        assertFalse(h.mic.isOpen)
        assertFalse(h.focus.held)
        assertTrue(h.wake.closed && h.vadEngine.closed && h.recognizer.closed)
        assertEquals(1, h.sessionEnds)
    }

    @Test
    fun `parar escutando solta o microfone e os motores`() = runTest {
        val h = Harness(this)
        h.start()
        runCurrent()
        h.controller.stop()
        runCurrent()
        assertEquals(AssistantState.Stopped, h.state)
        assertFalse(h.mic.isOpen)
        assertTrue(h.recognizer.closed)
        assertEquals(1, h.sessionEnds)
    }

    @Test
    fun `falha ao carregar modelos vira Error e tentar de novo funciona`() = runTest {
        val h = Harness(this)
        h.loadFailure = ModelLoadException("Falha ao baixar os modelos: sem rede")
        h.start()
        runCurrent()
        assertEquals(AssistantState.Error("Falha ao baixar os modelos: sem rede"), h.state)
        assertEquals(0, h.mic.starts)
        assertEquals(1, h.sessionEnds)

        h.controller.stop() // o serviço chama ao se encerrar: o erro continua visível
        runCurrent()
        assertTrue(h.state is AssistantState.Error)

        h.loadFailure = null
        h.start()
        runCurrent()
        assertEquals(AssistantState.Listening, h.state)
        assertEquals(2, h.loads)
    }

    @Test
    fun `progresso do download aparece em Preparing`() = runTest {
        val h = Harness(this)
        h.loadGate = CompletableDeferred()
        h.start()
        runCurrent()
        assertEquals(AssistantState.Preparing(0.5f), h.state)
        h.loadGate!!.complete(Unit)
        runCurrent()
        assertEquals(AssistantState.Listening, h.state)
    }

    @Test
    fun `falha do microfone para a sessao com erro`() = runTest {
        val h = Harness(this)
        h.start()
        runCurrent()
        h.mic.failureFlow.emit("AudioRecord.read devolveu -6 (READ_FAILED)")
        runCurrent()
        assertEquals(AssistantState.Error("Microfone: AudioRecord.read devolveu -6 (READ_FAILED)"), h.state)
        assertFalse(h.mic.isOpen)
        assertEquals(1, h.sessionEnds)
    }

    @Test
    fun `microfone que nao abre vira Error`() = runTest {
        val h = Harness(this)
        h.mic.failNextStart = "Microfone indisponível (em uso por outro app?)"
        h.start()
        runCurrent()
        assertEquals(AssistantState.Error("Microfone indisponível (em uso por outro app?)"), h.state)
    }

    @Test
    fun `TTS indisponivel mostra a resposta e avisa`() = runTest {
        val h = Harness(this)
        h.synth.unavailable = true
        h.start()
        runCurrent()
        h.speakCommand()
        runCurrent()
        assertEquals("São dez horas. Algo mais?", h.controller.messages.value.last().text)
        assertEquals("Sem voz: TTS indisponível", h.controller.notice.value)
        advanceTimeBy(AssistantConfig().reopenMicDelayMs + 1)
        runCurrent()
        assertEquals(AssistantState.Listening, h.state)
    }

    @Test
    fun `historico fica limitado as ultimas N trocas`() = runTest {
        val h = Harness(this, AssistantConfig(maxHistoryExchanges = 2))
        h.synth.autoFinish = true
        h.chat.reply = { msgs -> flow { emit(ChatChunk("r:" + msgs.last().content)) } }
        h.start()
        runCurrent()
        for (i in 1..4) {
            h.controller.submitText("p$i")
            runCurrent()
            advanceTimeBy(AssistantConfig().reopenMicDelayMs + 1)
            runCurrent()
            assertEquals(AssistantState.Listening, h.state)
        }
        assertEquals(
            listOf("p2", "r:p2", "p3", "r:p3", "p4"),
            h.chat.requests.last().second.map { it.content },
        )
        assertEquals(8, h.controller.messages.value.size)
    }

    @Test
    fun `texto sem sessao responde so na tela`() = runTest {
        val h = Harness(this)
        h.controller.submitText("oi")
        runCurrent()
        assertEquals(AssistantState.Stopped, h.state)
        assertTrue(h.synth.spoken.isEmpty())
        assertEquals(0, h.mic.starts)
        assertEquals(listOf("oi", "São dez horas. Algo mais?"), h.controller.messages.value.map { it.text })
    }

    @Test
    fun `limpar conversa zera tela e contexto`() = runTest {
        val h = Harness(this)
        h.controller.submitText("oi")
        runCurrent()
        h.controller.clearConversation()
        runCurrent()
        assertTrue(h.controller.messages.value.isEmpty())
        h.controller.submitText("de novo")
        runCurrent()
        assertEquals(listOf(ChatMessage("user", "de novo")), h.chat.requests.last().second)
    }

    private companion object {
        const val CHUNK = 1_600 // 100 ms
        const val WAKE_LEVEL = 0.9f
        val WAKE = FloatArray(CHUNK) { WAKE_LEVEL }
        val SPEECH = FloatArray(CHUNK) { 0.5f }
        val SILENCE = FloatArray(CHUNK)
    }
}
