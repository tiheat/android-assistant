package com.tiago.androidassistant.core

import com.tiago.androidassistant.R
import com.tiago.androidassistant.audio.stt.SpeechRecognizer
import com.tiago.androidassistant.ui.assistant.AssistantPresentation
import com.tiago.androidassistant.audio.tts.SpeechSynthesizer
import com.tiago.androidassistant.audio.tts.TtsEvent
import com.tiago.androidassistant.audio.tts.TtsTimeouts
import com.tiago.androidassistant.audio.vad.VadEngine
import com.tiago.androidassistant.audio.vad.VadSegment
import com.tiago.androidassistant.audio.vad.VoiceActivityDetector
import com.tiago.androidassistant.audio.wake.WakeWordDetection
import com.tiago.androidassistant.audio.wake.WakeWordDetector
import com.tiago.androidassistant.agent.AgentMode
import com.tiago.androidassistant.agent.AgentTools
import com.tiago.androidassistant.agent.AgentTurn
import com.tiago.androidassistant.agent.LiteLlmAgentTools
import com.tiago.androidassistant.agent.McpCallResult
import com.tiago.androidassistant.agent.RemoteToolClient
import com.tiago.androidassistant.agent.SearchResult
import com.tiago.androidassistant.agent.ToolAssessment
import com.tiago.androidassistant.agent.ToolDecision
import com.tiago.androidassistant.agent.ToolInfo
import com.tiago.androidassistant.agent.ToolMessages
import com.tiago.androidassistant.agent.ToolOutcome
import com.tiago.androidassistant.agent.ToolPolicy
import com.tiago.androidassistant.agent.ToolRegistry
import com.tiago.androidassistant.agent.ToolRisk
import com.tiago.androidassistant.agent.ToolTarget
import com.tiago.androidassistant.data.AppSettings
import com.tiago.androidassistant.llm.ChatChunk
import com.tiago.androidassistant.llm.ChatClient
import com.tiago.androidassistant.llm.ChatEvent
import com.tiago.androidassistant.llm.ChatMessage
import com.tiago.androidassistant.llm.LlmConfig
import com.tiago.androidassistant.llm.LlmException
import com.tiago.androidassistant.llm.RetryNotice
import com.tiago.androidassistant.llm.ToolCall
import com.tiago.androidassistant.llm.ToolDefinition
import com.tiago.androidassistant.llm.VoiceSystemPrompt
import com.tiago.androidassistant.observability.Attr
import com.tiago.androidassistant.observability.ErrorCategory
import com.tiago.androidassistant.observability.RecordingTelemetry
import com.tiago.androidassistant.observability.SpanOp
import com.tiago.androidassistant.observability.SpanResult
import com.tiago.androidassistant.observability.Telemetry
import com.tiago.androidassistant.observability.TelemetryAttrs
import com.tiago.androidassistant.observability.TelemetryEvent
import com.tiago.androidassistant.observability.TelemetrySpan
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.onStart
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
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
            return if (samples.any { it == WAKE_LEVEL }) listOf(WakeWordDetection("OI_LUME", processed)) else emptyList()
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
        override var notice: String? = null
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

        var retryNotice: RetryNotice? = null

        /** Roteiro com ferramentas: (nº do pedido, mensagens) → eventos; null = só o texto de [reply]. */
        var events: ((Int, List<ChatMessage>) -> Flow<ChatEvent>)? = null
        val toolsSeen = mutableListOf<List<ToolDefinition>>()

        override fun streamEvents(
            config: LlmConfig,
            messages: List<ChatMessage>,
            tools: List<ToolDefinition>,
            onRetry: (RetryNotice) -> Unit,
        ): Flow<ChatEvent> {
            toolsSeen += tools
            val script = events ?: return super.streamEvents(config, messages, tools, onRetry)
            requests += config to messages
            return script(requests.size - 1, messages)
        }

        override fun streamChat(config: LlmConfig, messages: List<ChatMessage>): Flow<ChatChunk> {
            requests += config to messages
            return reply(messages)
        }

        override fun streamChat(
            config: LlmConfig,
            messages: List<ChatMessage>,
            onRetry: (RetryNotice) -> Unit,
        ): Flow<ChatChunk> = streamChat(config, messages).onStart {
            // Na prática o retry (espera de segundos) precede qualquer texto; o delay reproduz isso.
            retryNotice?.let { onRetry(it); kotlinx.coroutines.delay(100) }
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

        /** Marcas de [beginTurn]/[endTurn] (voz fixa no turno, issue #79). */
        val turns = mutableListOf<String>()
        override fun beginTurn() {
            turns += "begin"
        }
        override fun endTurn() {
            turns += "end"
        }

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
        var grant = true
        var onLost: (() -> Unit)? = null
        override fun acquire(onLost: () -> Unit): Boolean {
            acquires++
            if (!grant) return false
            held = true
            this.onLost = onLost
            return true
        }

        override fun release() {
            held = false
        }
    }

    private class FakeCues : AudioCues {
        var wakes = 0
        var errors = 0
        override fun onWake() {
            wakes++
        }

        override fun onError() {
            errors++
        }
    }

    private class FakeWakeLock : CpuWakeLock {
        var held = false
        var acquires = 0
        override fun acquire() {
            held = true
            acquires++
        }

        override fun release() {
            held = false
        }
    }

    private class FakeAgentTools(
        var defs: List<ToolDefinition> = listOf(ToolDefinition.Mcp("ha"), ToolRegistry.webSearchDefinition),
        var result: suspend (ToolCall) -> ToolOutcome = { ToolOutcome("São 10:00.") },
        /** `null` = tudo permitido (os testes do laço da Fase 2 não dependem da guarda). */
        var assessment: ((ToolCall, AgentTurn) -> ToolAssessment)? = null,
    ) : AgentTools {
        val runs = mutableListOf<Pair<ToolCall, AgentTurn>>()
        val confirmed = mutableListOf<Boolean>()
        override fun definitions(turn: AgentTurn): List<ToolDefinition> = defs
        override fun assess(call: ToolCall, turn: AgentTurn): ToolAssessment =
            assessment?.invoke(call, turn) ?: ToolAssessment(ToolInfo(call.name, ToolTarget.Local(call.name), ToolRisk.READ), ToolDecision.Allow)
        override suspend fun run(call: ToolCall, turn: AgentTurn, confirmed: Boolean): ToolOutcome {
            runs += call to turn
            this.confirmed += confirmed
            return result(call)
        }
    }

    private inner class Harness(
        scope: TestScope,
        config: AssistantConfig = AssistantConfig(voiceDraftHoldMs = 0),
        logLlmDiagnostics: Boolean = true,
        diagnostics: AudioDiagnostics = AudioDiagnostics.None,
        agentTools: AgentTools = AgentTools.None,
        telemetry: Telemetry = Telemetry.None,
    ) {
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
        var loadProgress: Float? = 0.5f
        var loads = 0
        var wakeLoads = 0
        var vadLoads = 0
        var recognizerLoads = 0
        var recognizerGate: CompletableDeferred<Unit>? = null
        var localRecognizerLoads = 0
        var sessionEnds = 0
        val cues = FakeCues()
        val wakeLock = FakeWakeLock()
        var surfaceShows = 0
        var requiresDownloadValue = false
        val downloadModes = mutableListOf<ModelDownloadMode>()
        val logs = mutableListOf<Pair<String, Throwable?>>()
        var locked = false

        /** [DeviceLock.lockPeriod]: incrementar = desbloqueio real ou tela apagada. */
        var lockPeriod = 0L

        val controller = AssistantController(
            scope = scope.backgroundScope,
            engineLoader = object : VoiceEngineLoader {
                override suspend fun ensureModels(onProgress: (Float?) -> Unit, downloadMode: ModelDownloadMode) {
                    downloadModes += downloadMode
                    loads++
                    onProgress(loadProgress)
                    loadGate?.await()
                    loadFailure?.let { throw it }
                }

                override fun requiresDownload(): Boolean = requiresDownloadValue

                override suspend fun loadWake(): WakeWordDetector {
                    wakeLoads++
                    wake.closed = false
                    return wake
                }

                override suspend fun loadVad(): VoiceActivityDetector {
                    vadLoads++
                    vadEngine.closed = false
                    return VoiceActivityDetector(vadEngine)
                }

                override suspend fun loadRecognizer(): SpeechRecognizer {
                    recognizerLoads++
                    recognizerGate?.await()
                    recognizer.closed = false
                    return recognizer
                }

                override suspend fun loadLocalRecognizer(): SpeechRecognizer {
                    localRecognizerLoads++
                    recognizer.closed = false
                    return recognizer
                }
            },
            microphone = mic,
            chatClient = chat,
            synthesizer = synth,
            settings = { settings },
            audioFocus = focus,
            cues = cues,
            wakeLock = wakeLock,
            config = config,
            log = { message, error -> logs += message to error },
            logLlmDiagnostics = logLlmDiagnostics,
            diagnostics = diagnostics,
            surface = { surfaceShows++ },
            deviceLock = object : DeviceLock {
                override fun isLocked() = locked
                override fun lockPeriod() = lockPeriod
            },
            agentTools = agentTools,
            clock = { scope.testScheduler.currentTime },
            telemetry = telemetry,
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
    fun `aviso do reconhecedor (reserva do aparelho) aparece sem tom e o comando segue`() = runTest {
        val h = Harness(this)
        h.recognizer.notice = "Transcrição do servidor falhou (HTTP 503); usei a do aparelho."
        h.start()
        runCurrent()
        h.speakCommand()
        runCurrent()
        assertEquals(AssistantState.SpeakingListening, h.state)
        assertEquals(h.recognizer.notice, h.controller.notice.value)
        assertEquals(0, h.cues.errors)
        assertEquals(listOf(ChatMessage("user", "que horas são")), h.chat.requests.single().second)
    }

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
        assertEquals(1, h.cues.wakes)
        assertTrue("wake lock desde a wake word", h.wakeLock.held)
        assertTrue(h.focus.held)

        h.mic.emit(SPEECH, times = 3)
        runCurrent()
        assertEquals(AssistantState.Capturing(speechDetected = true), h.state)

        h.mic.emit(SILENCE, times = 2)
        runCurrent()
        assertFalse("microfone solto logo depois da resposta", h.mic.isOpen)
        // Texto completo com o TTS ainda falando (ADR 0031): turno liberado, fala segue em cauda.
        assertEquals(AssistantState.SpeakingListening, h.state)
        assertEquals(MessageStatus.DONE, h.controller.messages.value.last().status)
        assertTrue("CPU segura com o mic fechado", h.wakeLock.held)
        assertEquals(1, h.recognizer.inputs.size)
        assertTrue(h.recognizer.inputs[0].isNotEmpty())

        val (config, request) = h.chat.requests.single()
        assertEquals(VoiceSystemPrompt.compose("Seja breve.", UNLOCKED_NO_TOOLS), config.systemPrompt)
        assertEquals("modelo", config.model)
        assertEquals(listOf(ChatMessage("user", "que horas são")), request)
        assertEquals(listOf("São dez horas.", "Algo mais?"), h.synth.spoken)

        advanceTimeBy(AssistantConfig().reopenMicDelayMs + 1)
        runCurrent()
        assertTrue("KWS de volta durante a cauda da fala", h.mic.isOpen)
        assertEquals(AssistantState.SpeakingListening, h.state)
        assertTrue("foco segue com a fala", h.focus.held)
        h.synth.finish()
        runCurrent()
        assertEquals(AssistantState.Listening, h.state)
        assertTrue(h.mic.isOpen)
        assertEquals(2, h.mic.starts)
        assertFalse(h.focus.held)
        assertTrue("escuta contínua segura a CPU também em Listening", h.wakeLock.held)
        assertTrue("Whisper solto depois do turno", h.recognizer.closed)
        assertTrue("VAD solto depois do turno", h.vadEngine.closed)
        assertFalse("KWS residente", h.wake.closed)
        assertNull(h.controller.notice.value)
        assertEquals(0, h.cues.errors)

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
    fun `prompt base de fala vai ao LLM mesmo sem prompt personalizado`() = runTest {
        val h = Harness(this)
        h.settings = AppSettings(baseUrl = "http://llm.local", model = "modelo", systemPrompt = "")
        h.controller.submitText("oi")
        runCurrent()
        assertEquals(VoiceSystemPrompt.compose("", UNLOCKED_NO_TOOLS), h.chat.requests.single().first.systemPrompt)
    }

    @Test
    fun `fala sanitizada mas tela e historico guardam o texto original`() = runTest {
        val h = Harness(this)
        h.synth.autoFinish = true
        h.chat.reply = {
            flow {
                emit(ChatChunk("**Olá** 😊! "))
                emit(ChatChunk("Tudo bem?"))
            }
        }
        h.start()
        runCurrent()
        h.speakCommand()
        runCurrent()
        assertEquals(listOf("Olá!", "Tudo bem?"), h.synth.spoken)
        assertEquals("**Olá** 😊! Tudo bem?", h.controller.messages.value.last().text)
        advanceTimeBy(AssistantConfig().reopenMicDelayMs + 1)
        runCurrent()

        h.recognizer.result = "e você?"
        h.speakCommand()
        runCurrent()
        assertEquals(
            ChatMessage("assistant", "**Olá** 😊! Tudo bem?"),
            h.chat.requests.last().second[1],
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

        assertEquals("Erro do LLM: Erro no servidor do LLM. Tente novamente em instantes.", h.controller.notice.value)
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
    fun `erro HTTP do LLM mostra aviso amigavel e corpo so vai para o log em debug`() = runTest {
        val h = Harness(this)
        val body = """{"error":{"message":"chave sk-mascarada em http://interno.local"}}"""
        h.chat.reply = { flow { throw LlmException.Http(401, body) } }
        h.start()
        runCurrent()
        h.speakCommand()
        runCurrent()

        val notice = h.controller.notice.value!!
        assertEquals("Erro do LLM: Chave de API inválida ou sem permissão.", notice)
        assertFalse(notice.contains("sk-mascarada"))
        assertFalse(notice.contains("interno.local"))
        assertTrue("corpo fica no log de diagnóstico", h.logs.any { it.first.contains("sk-mascarada") })
    }

    @Test
    fun `log de falha HTTP em release nao inclui corpo nem throwable`() = runTest {
        val h = Harness(this, logLlmDiagnostics = false)
        val body = """{"error":{"message":"chave sk-mascarada em http://interno.local"}}"""
        h.chat.reply = { flow { throw LlmException.Http(401, body) } }
        h.start()
        runCurrent()
        h.speakCommand()
        runCurrent()

        assertTrue(h.logs.any { it.first == "Falha no LLM: HTTP 401" && it.second == null })
        assertFalse(h.logs.any { it.first.contains("sk-mascarada") })
        assertFalse(h.logs.any { it.second?.message?.contains("sk-mascarada") == true })
    }

    @Test
    fun `formatador do log de falha inclui corpo e diagnostico so com includeBody`() {
        val secret = "sk-mascarada http://interno.local"
        val http = LlmException.Http(401, secret)
        val shortHttp = AssistantController.llmFailureLogDetail(http, includeBody = false)
        assertEquals("HTTP 401", shortHttp)
        assertFalse(shortHttp.contains("sk-mascarada"))
        assertTrue(AssistantController.llmFailureLogDetail(http, includeBody = true).contains(secret))

        val protocol = LlmException.Protocol(
            "O servidor enviou uma resposta inválida.",
            diagnostic = "Evento SSE inválido: {\"secret\":\"$secret\"}",
        )
        val shortProtocol = AssistantController.llmFailureLogDetail(protocol, includeBody = false)
        assertEquals("O servidor enviou uma resposta inválida.", shortProtocol)
        assertFalse(shortProtocol.contains("sk-mascarada"))
        assertTrue(AssistantController.llmFailureLogDetail(protocol, includeBody = true).contains(secret))
    }

    @Test
    fun `fragmento SSE invalido nao aparece na tela e so vai para o log em debug`() = runTest {
        val raw = """{"quebrado":"sk-mascarada"}"""
        val h = Harness(this)
        h.chat.reply = {
            flow {
                throw LlmException.Protocol(
                    "O servidor enviou uma resposta inválida.",
                    diagnostic = "Evento SSE inválido: $raw",
                )
            }
        }
        h.start()
        runCurrent()
        h.speakCommand()
        runCurrent()

        val notice = h.controller.notice.value!!
        assertEquals("Erro do LLM: O servidor enviou uma resposta inválida.", notice)
        assertFalse(notice.contains("sk-mascarada"))
        assertTrue(h.logs.any { it.first.contains("sk-mascarada") })
    }

    @Test
    fun `avisos HTTP por status sao curtos e sem corpo`() {
        val body = """{"error":{"message":"sk-mascarada http://10.0.0.5/v1"}}"""
        assertEquals(
            "Erro do LLM: Chave de API inválida ou sem permissão.",
            AssistantController.llmErrorMessage(LlmException.Http(403, body)),
        )
        assertTrue(AssistantController.llmErrorMessage(LlmException.Http(404, body)).contains("Modelo não encontrado"))
        assertTrue(AssistantController.llmErrorMessage(LlmException.Http(429, body)).contains("Limite"))
        assertTrue(AssistantController.llmErrorMessage(LlmException.Http(503, body)).contains("servidor"))
        val other = AssistantController.llmErrorMessage(LlmException.Http(418, body))
        assertTrue(other.contains("418"))
        assertFalse(other.contains("sk-mascarada"))
        assertFalse(other.contains("10.0.0.5"))
    }

    @Test
    fun `erro Stream no meio do stream mantem parcial como falho e mostra a mensagem`() = runTest {
        val h = Harness(this)
        h.chat.reply = {
            flow {
                emit(ChatChunk("Começo da resposta. "))
                throw LlmException.Stream("modelo sobrecarregado")
            }
        }
        h.start()
        runCurrent()
        h.speakCommand()
        runCurrent()

        val reply = h.controller.messages.value.last()
        assertEquals(MessageStatus.FAILED, reply.status)
        assertEquals("Começo da resposta. ", reply.text)
        assertEquals("Erro do LLM: modelo sobrecarregado", h.controller.notice.value)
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
        assertEquals(AssistantState.SpeakingListening, h.state)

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
        assertEquals(AssistantState.SpeakingListening, h.state)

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
        assertTrue(h.wake.closed)
        assertEquals("Whisper nem carregou só escutando", 0, h.recognizerLoads)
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
    fun `sessao que terminou nao conta como ativa e tentar de novo abre outra`() = runTest {
        val h = Harness(this)
        h.start()
        runCurrent()
        assertTrue(h.controller.hasActiveSession())
        h.mic.failureFlow.emit("captura interrompida")
        runCurrent()
        assertTrue(h.state is AssistantState.Error)
        // O serviço consulta isto no onSessionEnd: a sessão que falhou já não conta.
        assertFalse(h.controller.hasActiveSession())
        h.start()
        runCurrent()
        assertEquals(AssistantState.Listening, h.state)
        assertTrue(h.controller.hasActiveSession())
        assertTrue(h.mic.isOpen)
        h.controller.stop()
        runCurrent()
        assertFalse(h.controller.hasActiveSession())
        assertEquals(2, h.sessionEnds)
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
        val h = Harness(this, AssistantConfig(maxHistoryExchanges = 2, voiceDraftHoldMs = 0))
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
    fun `retry longo avisa na tela e fala so acima de 4 s, sem poluir a resposta`() = runTest {
        val h = Harness(this)
        h.start()
        runCurrent()
        h.chat.retryNotice = RetryNotice(attempt = 2, delayMs = 6_000)
        h.speakCommand()
        runCurrent()
        advanceTimeBy(200)
        runCurrent()
        assertEquals(AssistantController.SPOKEN_RETRYING.trim(), h.synth.spoken.first())
        assertEquals(listOf("São dez horas.", "Algo mais?"), h.synth.spoken.drop(1))
        assertEquals("a resposta não carrega o aviso", "São dez horas. Algo mais?", h.controller.messages.value.last().text)
        assertTrue("aviso de retry some ao chegar texto", h.controller.notice.value != AssistantController.NOTICE_RETRYING)
        // Issue #80: o que foi falado aparece em caixa própria, antes da resposta.
        val items = h.controller.messages.value
        assertEquals(listOf(MessageKind.USER, MessageKind.INTERIM, MessageKind.REPLY), items.map { it.kind })
        assertEquals(AssistantController.SPOKEN_RETRYING.trim(), items[1].text)
    }

    @Test
    fun `retry de 3 s so avisa na tela e nao fala`() = runTest {
        val h = Harness(this)
        h.start()
        runCurrent()
        h.chat.retryNotice = RetryNotice(attempt = 2, delayMs = 3_000)
        h.chat.reply = { flow { emit(ChatChunk("Ok.")) } }
        h.speakCommand()
        runCurrent()
        advanceTimeBy(200)
        runCurrent()
        assertEquals(listOf("Ok."), h.synth.spoken)
        assertTrue("sem fala, sem caixa intermediária", h.controller.messages.value.none { it.kind == MessageKind.INTERIM })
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

    // ------------------------------------------------------------ revisão A2/A3/B1-B3

    private fun TestScope.backToListening(h: Harness) {
        advanceTimeBy(AssistantConfig().reopenMicDelayMs + 1)
        runCurrent()
        assertEquals(AssistantState.Listening, h.state)
    }

    @Test
    fun `A3 - falhas no caminho de voz tocam o tom de erro`() = runTest {
        val h = Harness(this)
        h.start()
        runCurrent()

        // "não ouvi"
        h.mic.emit(WAKE)
        h.mic.emit(SILENCE, times = 60)
        runCurrent()
        assertEquals(AssistantController.NOTICE_NO_SPEECH, h.controller.notice.value)
        assertEquals(1, h.cues.errors)
        backToListening(h)

        // erro do LLM
        h.chat.reply = { flow { throw LlmException.Http(502, "bad gateway") } }
        h.speakCommand()
        runCurrent()
        assertEquals(2, h.cues.errors)
        backToListening(h)

        // sem configuração
        h.settings = AppSettings()
        h.speakCommand()
        runCurrent()
        assertEquals(AssistantController.NOTICE_NOT_CONFIGURED, h.controller.notice.value)
        assertEquals(3, h.cues.errors)
        backToListening(h)

        // transcrição vazia
        h.recognizer.result = ""
        h.speakCommand()
        runCurrent()
        assertEquals(4, h.cues.errors)
        assertEquals(4, h.cues.wakes)
    }

    @Test
    fun `A3 - texto sem sessao nao toca tom`() = runTest {
        val h = Harness(this)
        h.settings = AppSettings()
        h.controller.submitText("oi")
        runCurrent()
        assertEquals(AssistantController.NOTICE_NOT_CONFIGURED, h.controller.notice.value)
        assertEquals(0, h.cues.errors)
    }

    @Test
    fun `A3 - falha da sessao toca o tom de erro`() = runTest {
        val h = Harness(this)
        h.loadFailure = ModelLoadException("sem rede")
        h.start()
        runCurrent()
        assertEquals(1, h.cues.errors)
    }

    @Test
    fun `A2 - wake lock liberado ao cancelar, em erro de microfone e ao parar`() = runTest {
        val h = Harness(this)
        h.chat.reply = { flow { awaitCancellation() } }
        h.start()
        runCurrent()
        assertTrue("escutando segura a CPU (tela apagada)", h.wakeLock.held)

        h.speakCommand()
        runCurrent()
        assertEquals(AssistantState.Thinking, h.state)
        assertTrue(h.wakeLock.held)
        h.controller.cancelTurn()
        runCurrent()
        backToListening(h)
        assertTrue("cancelar a interação não solta a escuta", h.wakeLock.held)

        h.speakCommand()
        runCurrent()
        assertTrue(h.wakeLock.held)
        h.mic.failureFlow.emit("x") // falha só chega com o mic aberto em produção; aqui força o caminho de erro
        runCurrent()
        assertTrue(h.state is AssistantState.Error)
        assertFalse(h.wakeLock.held)

        h.start()
        runCurrent()
        h.speakCommand()
        runCurrent()
        assertTrue(h.wakeLock.held)
        h.controller.stop()
        runCurrent()
        assertEquals(AssistantState.Stopped, h.state)
        assertFalse(h.wakeLock.held)
    }

    @Test
    fun `B1 - stop durante um start que ainda espera nao deixa sessao orfa`() = runTest {
        val h = Harness(this)
        // Interação por texto avulsa cujo cancelamento demora: start() fica em cancelAndJoin.
        h.chat.reply = {
            flow {
                try {
                    awaitCancellation()
                } finally {
                    kotlinx.coroutines.withContext(kotlinx.coroutines.NonCancellable) { kotlinx.coroutines.delay(100) }
                }
            }
        }
        h.controller.submitText("oi")
        runCurrent()
        assertEquals(AssistantState.Thinking, h.state)

        h.start()
        h.controller.stop()
        runCurrent()
        advanceTimeBy(1_000)
        runCurrent()

        assertEquals(AssistantState.Stopped, h.state)
        assertFalse("microfone aberto por sessão órfã", h.mic.isOpen)
        assertEquals(h.loads, h.sessionEnds) // toda sessão criada terminou
    }

    @Test
    fun `B1 - dois start seguidos criam uma sessao so`() = runTest {
        val h = Harness(this)
        h.chat.reply = {
            flow {
                try {
                    awaitCancellation()
                } finally {
                    kotlinx.coroutines.withContext(kotlinx.coroutines.NonCancellable) { kotlinx.coroutines.delay(100) }
                }
            }
        }
        h.controller.submitText("oi")
        runCurrent()
        h.start()
        h.start()
        runCurrent()
        advanceTimeBy(1_000)
        runCurrent()
        assertEquals(AssistantState.Listening, h.state)
        assertEquals(1, h.loads)
        assertEquals(1, h.mic.starts)
    }

    @Test
    fun `B2 - TTS que nao termina sem cauda para no teto do turno`() = runTest {
        // Invocação de uma interação só (sem escuta depois): a fala não vira cauda e o teto vale.
        val h = Harness(this, AssistantConfig(replyTimeoutMs = 10_000, voiceDraftHoldMs = 0))
        h.loadProgress = null
        h.invoke()
        runCurrent()
        h.speakOnlyCommand()
        runCurrent()
        assertEquals(AssistantState.Speaking, h.state)

        advanceTimeBy(9_000)
        runCurrent()
        assertEquals(AssistantState.Speaking, h.state)
        advanceTimeBy(1_001)
        runCurrent()
        assertEquals(AssistantController.NOTICE_REPLY_TIMEOUT, h.controller.notice.value)
        assertFalse(h.synth.isSpeaking.value)
        assertEquals(1, h.cues.errors)
        // O texto tinha chegado inteiro: fica como resposta.
        assertEquals(MessageStatus.DONE, h.controller.messages.value.last().status)
        runCurrent()
        assertEquals(AssistantState.Stopped, h.state)
        assertFalse(h.wakeLock.held)
    }

    @Test
    fun `P2-6 - TTS sem onDone sai pelo teto por frase bem antes do teto total`() = runTest {
        val h = Harness(this)
        h.start()
        runCurrent()
        h.speakCommand()
        runCurrent()
        assertEquals(AssistantState.SpeakingListening, h.state)

        val budget = TtsTimeouts.utteranceTimeoutMs("São dez horas.") +
            TtsTimeouts.utteranceTimeoutMs("Algo mais?")
        assertTrue("teto por frase menor que os 120 s", budget < AssistantConfig().replyTimeoutMs)

        advanceTimeBy(budget - 1)
        runCurrent()
        assertEquals(AssistantState.SpeakingListening, h.state)
        advanceTimeBy(2)
        runCurrent()

        assertFalse("sintetizador parado no teto por frase", h.synth.isSpeaking.value)
        assertTrue(h.synth.stopCalls > 0)
        assertEquals("Sem voz: ${TtsTimeouts.SPEECH_DRAIN_TIMEOUT_MESSAGE}", h.controller.notice.value)
        assertEquals(MessageStatus.DONE, h.controller.messages.value.last().status)
        backToListening(h)
        assertTrue(h.mic.isOpen)
    }

    @Test
    fun `P2-8 - modo de download e repassado ao loader`() = runTest {
        val h = Harness(this)
        h.start()
        runCurrent()
        assertEquals(listOf(ModelDownloadMode.ALLOW_METERED), h.downloadModes)
        assertEquals(AssistantState.Listening, h.state)

        h.controller.stop()
        runCurrent()
        h.controller.start(downloadMode = ModelDownloadMode.UNMETERED_ONLY)
        runCurrent()
        assertEquals(ModelDownloadMode.UNMETERED_ONLY, h.downloadModes.last())
        assertEquals(AssistantState.Listening, h.state)
    }

    @Test
    fun `P2-8 - restauracao automatica adiada em rede medida vira Error sem abrir mic`() = runTest {
        val h = Harness(this)
        h.loadFailure = ModelLoadException(METERED_DOWNLOAD_DEFERRED_MESSAGE)
        h.controller.start(downloadMode = ModelDownloadMode.UNMETERED_ONLY)
        runCurrent()
        assertEquals(AssistantState.Error(METERED_DOWNLOAD_DEFERRED_MESSAGE), h.state)
        assertEquals(0, h.mic.starts)
        assertEquals(listOf(ModelDownloadMode.UNMETERED_ONLY), h.downloadModes)
    }

    @Test
    fun `B2 - LLM travado volta a escutar depois do teto`() = runTest {
        val h = Harness(this, AssistantConfig(replyTimeoutMs = 10_000, voiceDraftHoldMs = 0))
        h.chat.reply = {
            flow {
                emit(ChatChunk("Começo"))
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
        advanceTimeBy(10_001)
        runCurrent()
        assertTrue(h.chat.cancelled)
        assertEquals(AssistantController.NOTICE_REPLY_TIMEOUT, h.controller.notice.value)
        assertEquals(MessageStatus.INTERRUPTED, h.controller.messages.value.last().status)
        backToListening(h)
    }

    @Test
    fun `B3 - foco recusado nao fala nem bipa e avisa`() = runTest {
        val h = Harness(this)
        h.focus.grant = false
        h.start()
        runCurrent()
        h.speakCommand()
        runCurrent()
        assertEquals(0, h.cues.wakes)
        assertTrue("não fala por cima da ligação", h.synth.spoken.isEmpty())
        assertEquals("São dez horas. Algo mais?", h.controller.messages.value.last().text)
        assertEquals(AssistantController.NOTICE_FOCUS_DENIED, h.controller.notice.value)
        assertEquals(0, h.cues.errors)
        backToListening(h)
        assertTrue(h.wakeLock.held)
    }

    @Test
    fun `perder o foco no meio da fala cancela a interacao`() = runTest {
        val h = Harness(this)
        h.start()
        runCurrent()
        h.speakCommand()
        runCurrent()
        assertEquals(AssistantState.SpeakingListening, h.state)
        h.focus.onLost!!.invoke()
        runCurrent()
        assertFalse(h.synth.isSpeaking.value)
        backToListening(h)
    }

    // ------------------------------------------------------------ invocação do sistema (fase 1)

    private fun Harness.invoke() = controller.invoke(onSessionEnd = { sessionEnds++ })

    /** Comando falado SEM wake word (a invocação do sistema já é explícita). */
    private fun Harness.speakOnlyCommand() {
        mic.emit(SPEECH, times = 3)
        mic.emit(SILENCE, times = 2)
    }

    // Issue #98: a fala transcrita entra no campo do composer e é enviada sozinha, uma vez só.

    private fun TestScope.draftHarness(): Harness {
        val h = Harness(this, config = AssistantConfig(voiceDraftHoldMs = 400))
        h.synth.autoFinish = true
        return h
    }

    @Test
    fun `wake word - fala transcrita fica no rascunho do composer e e enviada uma vez`() = runTest {
        val h = draftHarness()
        h.start()
        runCurrent()
        h.speakCommand()
        runCurrent()
        assertEquals(AssistantState.Transcribing, h.state)
        assertEquals("que horas são", h.controller.voiceDraft.value)
        assertTrue("ainda sem balão nem pedido", h.controller.messages.value.isEmpty() && h.chat.requests.isEmpty())

        advanceTimeBy(401)
        runCurrent()
        assertEquals(null, h.controller.voiceDraft.value)
        assertEquals(listOf(MessageRole.USER, MessageRole.ASSISTANT), h.controller.messages.value.map { it.role })
        assertEquals(1, h.chat.requests.size)
    }

    @Test
    fun `microfone do composer - mesma apresentacao do rascunho que a wake word`() = runTest {
        val h = draftHarness()
        h.loadProgress = null
        h.invoke()
        runCurrent()
        h.speakOnlyCommand()
        runCurrent()
        assertEquals(AssistantState.Transcribing, h.state)
        assertEquals("que horas são", h.controller.voiceDraft.value)
        assertEquals(AssistantPresentation.composerHint(h.state), R.string.assistant_input_transcribing)

        advanceTimeBy(401)
        runCurrent()
        assertEquals(null, h.controller.voiceDraft.value)
        assertEquals(1, h.chat.requests.size)
        assertEquals(1, h.controller.messages.value.count { it.role == MessageRole.USER })
    }

    @Test
    fun `sem texto transcrito ainda nao ha rascunho e cancelar durante a espera nao envia`() = runTest {
        val h = draftHarness()
        h.recognizer.gate = CompletableDeferred()
        h.start()
        runCurrent()
        h.speakCommand()
        runCurrent()
        assertEquals(AssistantState.Transcribing, h.state)
        assertEquals(null, h.controller.voiceDraft.value) // hint "Transcrevendo…" no composer

        h.recognizer.gate!!.complete(Unit)
        runCurrent()
        assertEquals("que horas são", h.controller.voiceDraft.value)
        h.controller.cancelTurn()
        runCurrent()
        advanceTimeBy(1_000)
        runCurrent()
        assertEquals(null, h.controller.voiceDraft.value)
        assertTrue(h.chat.requests.isEmpty())
        assertTrue(h.controller.messages.value.isEmpty())
    }

    @Test
    fun `texto digitado nao passa pelo rascunho de voz`() = runTest {
        val h = draftHarness()
        h.controller.submitText("oi")
        runCurrent()
        assertEquals(null, h.controller.voiceDraft.value)
        assertEquals(1, h.chat.requests.size)
    }

    @Test
    fun `invocacao sem sessao captura sem wake word e encerra tudo depois`() = runTest {
        val h = Harness(this)
        h.loadProgress = null
        h.synth.autoFinish = true
        h.invoke()
        runCurrent()
        assertEquals(AssistantState.Capturing(), h.state)
        assertEquals(1, h.cues.wakes)

        h.speakOnlyCommand()
        runCurrent()
        assertEquals(0L, h.wake.processed) // o KWS nem foi usado
        assertEquals("que horas são", h.chat.requests.single().second.last().content)
        assertEquals(AssistantState.Stopped, h.state)
        assertFalse(h.mic.isOpen)
        assertFalse(h.wakeLock.held)
        assertFalse(h.focus.held)
        assertTrue(h.recognizer.closed)
        assertEquals(1, h.sessionEnds)
        assertEquals("São dez horas. Algo mais?", h.controller.messages.value.last().text)
    }

    @Test
    fun `invocacao abre o microfone durante a carga e nao perde o comando`() = runTest {
        val h = Harness(this)
        h.loadProgress = null
        h.loadGate = CompletableDeferred()
        h.synth.autoFinish = true
        h.invoke()
        runCurrent()
        assertEquals(AssistantState.Preparing(null), h.state)
        assertTrue("microfone aberto já no preparo", h.mic.isOpen)

        h.speakOnlyCommand() // usuário fala enquanto o Whisper carrega
        h.loadGate!!.complete(Unit)
        runCurrent()
        assertEquals(1, h.chat.requests.size)
        assertEquals(AssistantState.Stopped, h.state)
    }

    @Test
    fun `invocacao que precisa baixar modelos nao segura o microfone no download`() = runTest {
        val h = Harness(this)
        h.loadProgress = 0.3f
        h.loadGate = CompletableDeferred()
        h.invoke()
        runCurrent()
        assertEquals(AssistantState.Preparing(0.3f), h.state)
        assertFalse(h.mic.isOpen)
        h.loadGate!!.complete(Unit)
        runCurrent()
        assertEquals(AssistantState.Capturing(), h.state)
        assertTrue(h.mic.isOpen)
    }

    @Test
    fun `invocacao com escuta continua antecipa o comando e volta a escutar`() = runTest {
        val h = Harness(this)
        h.synth.autoFinish = true
        h.start()
        runCurrent()
        assertEquals(AssistantState.Listening, h.state)

        h.invoke()
        runCurrent()
        assertEquals(AssistantState.Capturing(), h.state)
        h.speakOnlyCommand()
        runCurrent()
        backToListening(h)
        assertTrue(h.mic.isOpen)
        assertEquals(0, h.sessionEnds)

        h.controller.endInvocation() // fechar a superfície não desliga a escuta contínua
        runCurrent()
        assertEquals(AssistantState.Listening, h.state)
    }

    @Test
    fun `invocacao durante a fala interrompe e escuta de novo`() = runTest {
        val h = Harness(this)
        h.start()
        runCurrent()
        h.speakCommand()
        runCurrent()
        assertEquals(AssistantState.SpeakingListening, h.state)

        h.invoke()
        runCurrent()
        assertFalse(h.synth.isSpeaking.value)
        // Volta do laço + cauda do alto-falante antes de capturar (o eco da fala é descartado).
        advanceTimeBy(2 * AssistantConfig().reopenMicDelayMs + 1)
        runCurrent()
        assertEquals(AssistantState.Capturing(), h.state)
    }

    @Test
    fun `fechar a superficie encerra a sessao da invocacao`() = runTest {
        val h = Harness(this)
        h.loadProgress = null
        h.invoke()
        runCurrent()
        assertEquals(AssistantState.Capturing(), h.state)
        h.controller.endInvocation()
        runCurrent()
        assertEquals(AssistantState.Stopped, h.state)
        assertFalse(h.mic.isOpen)
        assertFalse(h.wakeLock.held)
        assertEquals(1, h.sessionEnds)
    }

    @Test
    fun `iniciar escuta durante a invocacao torna a sessao continua`() = runTest {
        val h = Harness(this)
        h.loadProgress = null
        h.synth.autoFinish = true
        h.invoke()
        runCurrent()
        h.start()
        runCurrent()
        h.speakOnlyCommand()
        runCurrent()
        backToListening(h)
        assertEquals(1, h.loads)
        assertEquals(0, h.sessionEnds)
    }

    @Test
    fun `invocacao sem ninguem falar avisa com tom e encerra`() = runTest {
        val h = Harness(this)
        h.loadProgress = null
        h.invoke()
        runCurrent()
        h.mic.emit(SILENCE, times = 60)
        runCurrent()
        assertEquals(AssistantController.NOTICE_NO_SPEECH, h.controller.notice.value)
        assertEquals(1, h.cues.errors)
        assertEquals(AssistantState.Stopped, h.state)
        assertFalse(h.mic.isOpen)
    }

    @Test
    fun `prazo sem fala da invocacao comeca no bipe e nao na carga`() = runTest {
        val h = Harness(this)
        h.loadProgress = null
        h.loadGate = CompletableDeferred()
        h.invoke()
        runCurrent()
        h.mic.emit(SILENCE, times = 40) // 4 s de silêncio enquanto os motores carregam
        h.loadGate!!.complete(Unit)
        runCurrent()
        assertTrue(h.state is AssistantState.Capturing)

        h.mic.emit(SILENCE, times = 59) // 5,9 s depois do bipe
        runCurrent()
        assertTrue("ainda ouvindo o comando", h.state is AssistantState.Capturing)
        h.mic.emit(SILENCE) // 6 s depois do bipe
        runCurrent()
        assertEquals(AssistantController.NOTICE_NO_SPEECH, h.controller.notice.value)
        assertEquals(AssistantState.Stopped, h.state)
    }

    @Test
    fun `diagnostico de atraso reflete so amostras enfileiradas apos DROP_OLDEST`() = runTest {
        val lags = mutableListOf<Long>()
        val diagnostics = object : AudioDiagnostics {
            override fun onListeningAudio(samples: FloatArray, lagSamples: Long) {
                lags += lagSamples
            }

            override fun onWake(keyword: String) = Unit
        }
        val h = Harness(this, diagnostics = diagnostics)
        h.start()
        runCurrent()
        h.mic.emit(SILENCE, times = 70) // canal guarda os 64 mais recentes; 6 descartados
        runCurrent()

        assertEquals(65, lags.size) // 1 recebido direto pelo select + 64 no canal
        assertEquals(64L * CHUNK, lags.first())
        assertEquals(0L, lags.last())
        assertTrue(lags.all { it <= 64L * CHUNK })
    }

    @Test
    fun `prazo sem fala da invocacao nao infla com backlog descartado pelo canal`() = runTest {
        val h = Harness(this)
        h.loadProgress = null
        h.loadGate = CompletableDeferred()
        h.invoke()
        runCurrent()
        // 80 blocos (8 s) enquanto carrega; o canal guarda só os 64 mais recentes.
        h.mic.emit(SILENCE, times = 80)
        h.loadGate!!.complete(Unit)
        runCurrent()
        assertTrue(h.state is AssistantState.Capturing)

        h.mic.emit(SILENCE, times = 59) // 5,9 s depois do bipe (além dos 64 blocos do backlog)
        runCurrent()
        assertTrue("ainda ouvindo o comando", h.state is AssistantState.Capturing)
        h.mic.emit(SILENCE) // 6 s depois do bipe
        runCurrent()
        assertEquals(AssistantController.NOTICE_NO_SPEECH, h.controller.notice.value)
        assertEquals(AssistantState.Stopped, h.state)
    }

    // ------------------------------------------------------------ fase 2: motores por etapa, wake lock

    @Test
    fun `KWS residente e Whisper e VAD por turno`() = runTest {
        val h = Harness(this)
        h.synth.autoFinish = true
        h.start()
        runCurrent()
        assertEquals(1, h.wakeLoads)
        assertEquals(0, h.recognizerLoads)
        assertEquals(0, h.vadLoads)

        repeat(2) {
            h.speakCommand()
            runCurrent()
            backToListening(h)
            assertTrue("Whisper fechado depois do turno", h.recognizer.closed)
            assertTrue("VAD fechado depois do turno", h.vadEngine.closed)
        }
        assertEquals("KWS carregado uma vez só", 1, h.wakeLoads)
        assertEquals(2, h.recognizerLoads)
        assertEquals(2, h.vadLoads)
        assertFalse(h.wake.closed)
    }

    @Test
    fun `invocacao one-shot nao carrega o KWS`() = runTest {
        val h = Harness(this)
        h.loadProgress = null
        h.synth.autoFinish = true
        h.invoke()
        runCurrent()
        h.speakOnlyCommand()
        runCurrent()
        assertEquals(AssistantState.Stopped, h.state)
        assertEquals(0, h.wakeLoads)
        assertEquals(1, h.recognizerLoads)
    }

    @Test
    fun `iniciar escuta durante a invocacao carrega o KWS depois do turno`() = runTest {
        val h = Harness(this)
        h.loadProgress = null
        h.synth.autoFinish = true
        h.invoke()
        runCurrent()
        h.start()
        runCurrent()
        h.speakOnlyCommand()
        runCurrent()
        backToListening(h)
        assertEquals(1, h.wakeLoads)
    }

    @Test
    fun `Whisper mais lento que a captura - transcreve quando carregar`() = runTest {
        val h = Harness(this)
        h.recognizerGate = CompletableDeferred()
        h.start()
        runCurrent()
        h.speakCommand()
        runCurrent()
        assertEquals(AssistantState.Transcribing, h.state)
        assertFalse("mic solto enquanto espera o Whisper", h.mic.isOpen)
        h.recognizerGate!!.complete(Unit)
        runCurrent()
        assertEquals(AssistantState.SpeakingListening, h.state)
    }

    @Test
    fun `cancelar a captura com o Whisper ainda carregando nao trava`() = runTest {
        val h = Harness(this)
        h.recognizerGate = CompletableDeferred()
        h.start()
        runCurrent()
        h.mic.emit(WAKE)
        runCurrent()
        assertTrue(h.state is AssistantState.Capturing)
        h.controller.cancelTurn()
        runCurrent()
        backToListening(h)
        assertTrue(h.vadEngine.closed)
        assertEquals(0, h.recognizer.inputs.size)
    }

    @Test
    fun `falha ao carregar o Whisper avisa e volta a escutar`() = runTest {
        val h = Harness(this)
        val failing = object : VoiceEngineLoader {
            override suspend fun ensureModels(onProgress: (Float?) -> Unit, downloadMode: ModelDownloadMode) = Unit
            override fun requiresDownload(): Boolean = false
            override suspend fun loadWake(): WakeWordDetector = h.wake
            override suspend fun loadVad() = VoiceActivityDetector(h.vadEngine)
            override suspend fun loadRecognizer(): SpeechRecognizer = throw ModelLoadException("Falha ao carregar Whisper: x")
        }
        val c = AssistantController(
            scope = backgroundScope, engineLoader = failing, microphone = h.mic, chatClient = h.chat,
            synthesizer = h.synth, settings = { h.settings }, cues = h.cues, wakeLock = h.wakeLock,
            deviceLock = DeviceLock.Unlocked,
        )
        c.start()
        runCurrent()
        h.speakCommand()
        runCurrent()
        assertEquals("Falha ao carregar Whisper: x", c.notice.value)
        assertEquals(1, h.cues.errors)
        advanceTimeBy(AssistantConfig().reopenMicDelayMs + 1)
        runCurrent()
        assertEquals(AssistantState.Listening, c.state.value)
    }

    @Test
    fun `wake lock da escuta e renovado antes do teto`() = runTest {
        val h = Harness(this)
        h.start()
        runCurrent()
        val first = h.wakeLock.acquires
        advanceTimeBy(AssistantConfig().wakeLockRefreshMs * 3 + 1)
        runCurrent()
        assertEquals(first + 3, h.wakeLock.acquires)
        assertTrue(h.wakeLock.held)
        h.controller.stop()
        runCurrent()
        assertFalse(h.wakeLock.held)
        val afterStop = h.wakeLock.acquires
        advanceTimeBy(AssistantConfig().wakeLockRefreshMs * 2)
        runCurrent()
        assertEquals("parou de renovar", afterStop, h.wakeLock.acquires)
    }

    // ------------------------------------------------------------ painel da wake word

    @Test
    fun `wake word abre o painel uma vez por interacao`() = runTest {
        val h = Harness(this)
        h.synth.autoFinish = true
        h.start()
        runCurrent()
        assertEquals(0, h.surfaceShows)
        h.speakCommand()
        runCurrent()
        assertEquals(1, h.surfaceShows)
        backToListening(h)
        h.speakCommand()
        runCurrent()
        assertEquals(2, h.surfaceShows)
    }

    @Test
    fun `invocacao do sistema e texto nao abrem o painel da wake word`() = runTest {
        val h = Harness(this)
        h.loadProgress = null
        h.synth.autoFinish = true
        h.start()
        runCurrent()
        h.invoke() // o sistema já abriu a superfície dele
        runCurrent()
        h.speakOnlyCommand()
        runCurrent()
        backToListening(h)
        h.controller.submitText("oi")
        runCurrent()
        backToListening(h)
        assertEquals(0, h.surfaceShows)
    }

    @Test
    fun `falha ao abrir o painel nao derruba a interacao`() = runTest {
        val h = Harness(this)
        val c = AssistantController(
            scope = backgroundScope,
            config = AssistantConfig(voiceDraftHoldMs = 0),
            engineLoader = object : VoiceEngineLoader {
                override suspend fun ensureModels(onProgress: (Float?) -> Unit, downloadMode: ModelDownloadMode) = Unit
                override fun requiresDownload(): Boolean = false
                override suspend fun loadWake(): WakeWordDetector = h.wake
                override suspend fun loadVad() = VoiceActivityDetector(h.vadEngine)
                override suspend fun loadRecognizer(): SpeechRecognizer = h.recognizer
            },
            microphone = h.mic, chatClient = h.chat, synthesizer = h.synth, settings = { h.settings },
            surface = { throw IllegalStateException("sem janela") },
            deviceLock = DeviceLock.Unlocked,
        )
        c.start()
        runCurrent()
        h.speakCommand()
        runCurrent()
        assertEquals(AssistantState.SpeakingListening, c.state.value)
    }

    // ------------------------------------------------------------ tela bloqueada

    /** Uma interação completa pela wake word, com a resposta "r:<pergunta>". */
    private fun TestScope.wakeTurn(h: Harness, question: String) {
        h.recognizer.result = question
        h.speakCommand()
        runCurrent()
        backToListening(h)
    }

    private fun Harness.lockedReplies() {
        synth.autoFinish = true
        chat.reply = { msgs -> flow { emit(ChatChunk("r:" + msgs.last().content)) } }
    }

    private fun Harness.lastRequest(): List<String> = chat.requests.last().second.map { it.content }

    @Test
    fun `wake word com o aparelho bloqueado nao manda a conversa anterior ao LLM`() = runTest {
        val h = Harness(this)
        h.lockedReplies()
        h.start()
        runCurrent()
        wakeTurn(h, "minha senha do banco é 1234")
        assertEquals(listOf("minha senha do banco é 1234"), h.lastRequest())

        h.locked = true
        wakeTurn(h, "o que eu falei antes?")
        assertEquals("só a pergunta atual", listOf("o que eu falei antes?"), h.lastRequest())
    }

    @Test
    fun `bloqueado mantem a continuidade so das trocas feitas desde o bloqueio`() = runTest {
        val h = Harness(this)
        h.lockedReplies()
        h.start()
        runCurrent()
        wakeTurn(h, "segredo")
        h.locked = true
        wakeTurn(h, "que horas são")
        wakeTurn(h, "e amanhã?")
        assertEquals(listOf("que horas são", "r:que horas são", "e amanhã?"), h.lastRequest())
    }

    @Test
    fun `ao desbloquear a conversa normal volta inteira e o contexto bloqueado e descartado`() = runTest {
        val h = Harness(this)
        h.lockedReplies()
        h.start()
        runCurrent()
        wakeTurn(h, "p1")
        h.locked = true
        wakeTurn(h, "b1")
        h.locked = false
        wakeTurn(h, "p2")
        assertEquals("histórico normal (inclui o que foi dito bloqueado)", listOf("p1", "r:p1", "b1", "r:b1", "p2"), h.lastRequest())

        // Bloqueou de novo: o contexto bloqueado anterior (b1) não volta.
        h.locked = true
        wakeTurn(h, "b2")
        assertEquals(listOf("b2"), h.lastRequest())
        assertEquals(8, h.controller.messages.value.size) // a tela do app guarda tudo
    }

    @Test
    fun `desbloqueado a continuidade da conversa segue como antes`() = runTest {
        val h = Harness(this)
        h.lockedReplies()
        h.start()
        runCurrent()
        wakeTurn(h, "p1")
        wakeTurn(h, "p2")
        assertEquals(listOf("p1", "r:p1", "p2"), h.lastRequest())
        wakeTurn(h, "p3")
        assertEquals(listOf("p1", "r:p1", "p2", "r:p2", "p3"), h.lastRequest())
    }

    @Test
    fun `invocacao do sistema na tela bloqueada comeca sem historico`() = runTest {
        val h = Harness(this)
        h.loadProgress = null
        h.lockedReplies()
        h.controller.submitText("conversa antiga")
        runCurrent()
        h.locked = true
        h.invoke()
        runCurrent()
        h.speakOnlyCommand()
        runCurrent()
        assertEquals(listOf("que horas são"), h.lastRequest())
        assertEquals(AssistantState.Stopped, h.state)
    }

    @Test
    fun `invocacao do sistema desbloqueada continua com o historico`() = runTest {
        val h = Harness(this)
        h.loadProgress = null
        h.lockedReplies()
        h.controller.submitText("conversa antiga")
        runCurrent()
        h.invoke()
        runCurrent()
        h.speakOnlyCommand()
        runCurrent()
        assertEquals(listOf("conversa antiga", "r:conversa antiga", "que horas são"), h.lastRequest())
    }

    @Test
    fun `nova invocacao bloqueada nao herda a troca da invocacao bloqueada anterior`() = runTest {
        val h = Harness(this)
        h.loadProgress = null
        h.lockedReplies()
        h.locked = true
        h.invoke()
        runCurrent()
        h.speakOnlyCommand()
        runCurrent()
        assertEquals(AssistantState.Stopped, h.state)

        h.recognizer.result = "o que perguntaram antes?"
        h.invoke()
        runCurrent()
        h.speakOnlyCommand()
        runCurrent()
        assertEquals(listOf("o que perguntaram antes?"), h.lastRequest())
    }

    @Test
    fun `fechar o painel bloqueado descarta o contexto bloqueado mesmo com a escuta continua`() = runTest {
        val h = Harness(this)
        h.lockedReplies()
        h.start()
        runCurrent()
        h.locked = true
        wakeTurn(h, "b1")
        h.controller.endInvocation()
        runCurrent()
        assertEquals(AssistantState.Listening, h.state) // escuta contínua segue
        wakeTurn(h, "b2")
        assertEquals(listOf("b2"), h.lastRequest())
    }

    @Test
    fun `resposta que termina depois do painel fechar nao volta ao contexto bloqueado`() = runTest {
        val h = Harness(this)
        h.start()
        runCurrent()
        h.locked = true
        h.recognizer.result = "b1"
        h.speakCommand()
        runCurrent()
        assertEquals(AssistantState.SpeakingListening, h.state)
        h.controller.endInvocation() // painel fechado durante a fala (escuta contínua segue)
        runCurrent()
        h.synth.finish()
        runCurrent()
        backToListening(h)
        h.lockedReplies()
        wakeTurn(h, "b2")
        assertEquals(listOf("b2"), h.lastRequest())
    }

    @Test
    fun `bloquear, desbloquear sem interagir e bloquear de novo descarta o contexto bloqueado`() = runTest {
        val h = Harness(this)
        h.lockedReplies()
        h.start()
        runCurrent()
        h.locked = true
        wakeTurn(h, "b1")
        // Desbloqueio real sem interação nem painel fechado (ex.: heads-up, "Abrir app").
        h.locked = false
        h.lockPeriod++ // ACTION_USER_PRESENT
        h.locked = true
        h.lockPeriod++ // ACTION_SCREEN_OFF
        wakeTurn(h, "b2")
        assertEquals(listOf("b2"), h.lastRequest())
    }

    @Test
    fun `tela apagada e acesa ainda bloqueada tambem comeca um novo contexto`() = runTest {
        val h = Harness(this)
        h.lockedReplies()
        h.start()
        runCurrent()
        h.locked = true
        wakeTurn(h, "b1")
        wakeTurn(h, "b2")
        assertEquals(listOf("b1", "r:b1", "b2"), h.lastRequest())
        h.lockPeriod++ // ACTION_SCREEN_OFF
        wakeTurn(h, "b3")
        assertEquals(listOf("b3"), h.lastRequest())
    }

    @Test
    fun `parar a sessao zera o contexto bloqueado`() = runTest {
        val h = Harness(this)
        h.lockedReplies()
        h.locked = true
        h.start()
        runCurrent()
        wakeTurn(h, "b1")
        h.controller.stop()
        runCurrent()
        h.start()
        runCurrent()
        wakeTurn(h, "b2")
        assertEquals(listOf("b2"), h.lastRequest())
    }

    @Test
    fun `limpar conversa zera o contexto bloqueado`() = runTest {
        val h = Harness(this)
        h.lockedReplies()
        h.locked = true
        h.start()
        runCurrent()
        wakeTurn(h, "b1")
        h.controller.clearConversation()
        runCurrent()
        wakeTurn(h, "b2")
        assertEquals(listOf("b2"), h.lastRequest())
    }

    @Test
    fun `contexto bloqueado fica limitado as ultimas 10 trocas`() = runTest {
        val h = Harness(this)
        h.lockedReplies()
        h.locked = true
        h.start()
        runCurrent()
        for (i in 1..12) wakeTurn(h, "b$i")
        val request = h.lastRequest()
        assertEquals(AssistantConfig().maxHistoryExchanges * 2 + 1, request.size)
        assertEquals(listOf("b2", "r:b2"), request.take(2))
        assertEquals("b12", request.last())
    }

    @Test
    fun `falha ao ler o bloqueio trata como bloqueado`() = runTest {
        val h = Harness(this)
        h.lockedReplies()
        val c = AssistantController(
            scope = backgroundScope,
            engineLoader = object : VoiceEngineLoader {
                override suspend fun ensureModels(onProgress: (Float?) -> Unit, downloadMode: ModelDownloadMode) = Unit
                override fun requiresDownload(): Boolean = false
                override suspend fun loadWake(): WakeWordDetector = h.wake
                override suspend fun loadVad() = VoiceActivityDetector(h.vadEngine)
                override suspend fun loadRecognizer(): SpeechRecognizer = h.recognizer
            },
            microphone = h.mic, chatClient = h.chat, synthesizer = h.synth, settings = { h.settings },
            deviceLock = object : DeviceLock {
                override fun isLocked() = if (h.locked) error("keyguard indisponível") else false
                override fun lockPeriod() = 0L
            },
        )
        c.submitText("segredo")
        runCurrent()
        h.locked = true
        c.submitText("e agora?")
        runCurrent()
        assertEquals(listOf("e agora?"), h.lastRequest())
    }

    // ------------------------------------------------------------ ferramentas (ADR 0024)

    private fun toolCallThen(answer: String, vararg calls: ToolCall): (Int, List<ChatMessage>) -> Flow<ChatEvent> = { index, _ ->
        flow {
            if (index == 0) emit(ChatEvent.ToolCalls(calls.toList())) else emit(ChatEvent.Text(answer))
        }
    }

    @Test
    fun `laco de ferramentas - executa, devolve como tool e responde - historico so com texto`() = runTest {
        val tools = FakeAgentTools()
        val h = Harness(this, agentTools = tools)
        val call = ToolCall("c1", "ha-llm__GetDateTime", "{}")
        h.chat.events = toolCallThen("São dez horas.", call)
        h.controller.submitText("que horas são?")
        runCurrent()

        assertEquals(2, h.chat.requests.size)
        assertEquals(
            listOf(
                ChatMessage("user", "que horas são?"),
                ChatMessage("assistant", "", toolCalls = listOf(call)),
                ChatMessage(ChatMessage.ROLE_TOOL, "São 10:00.", toolCallId = "c1"),
            ),
            h.chat.requests[1].second,
        )
        assertEquals(listOf(call), tools.runs.map { it.first })
        assertEquals(AgentMode.UNLOCKED, tools.runs.single().second.mode)
        assertEquals("São dez horas.", h.controller.messages.value.last().text)
        assertEquals(MessageStatus.DONE, h.controller.messages.value.last().status)
        assertTrue("ferramentas oferecidas em todas as voltas", h.chat.toolsSeen.all { it == tools.defs })

        // Próximo turno: o histórico leva só pergunta e resposta, sem as mensagens de ferramenta.
        h.chat.events = null
        h.controller.submitText("e agora?")
        runCurrent()
        assertEquals(
            listOf(
                ChatMessage("user", "que horas são?"),
                ChatMessage("assistant", "São dez horas."),
                ChatMessage("user", "e agora?"),
            ),
            h.chat.requests.last().second,
        )
    }

    @Test
    fun `alias, instrucao de modo e sessao mudam com o bloqueio`() = runTest {
        val tools = FakeAgentTools()
        val h = Harness(this, agentTools = tools)
        h.settings = AppSettings(baseUrl = "http://llm.local", model = "medio", apiKey = "k", systemPrompt = "Seja breve.")
        h.controller.submitText("oi")
        runCurrent()
        h.locked = true
        h.controller.submitText("oi de novo")
        runCurrent()

        val (unlocked, locked) = h.chat.requests.map { it.first }
        assertEquals("medio", unlocked.model)
        assertEquals("leve", locked.model)
        assertTrue(unlocked.systemPrompt!!.contains(VoiceSystemPrompt.MODE_UNLOCKED))
        assertTrue(locked.systemPrompt!!.contains(VoiceSystemPrompt.MODE_LOCKED))
        assertTrue("instruções do usuário seguem no fim", locked.systemPrompt!!.endsWith("Seja breve."))
        assertTrue(locked.systemPrompt!!.contains("buscar_web"))
        assertTrue(locked.systemPrompt!!.contains("GetLiveContext"))
        assertNotNull(unlocked.sessionId)
        assertNotNull(locked.sessionId)
        assertNotEquals("contexto bloqueado tem sessão própria", unlocked.sessionId, locked.sessionId)
    }

    @Test
    fun `sessao do LiteLLM fica estavel na conversa e muda ao limpar`() = runTest {
        val h = Harness(this, agentTools = FakeAgentTools())
        h.controller.submitText("um")
        runCurrent()
        h.controller.submitText("dois")
        runCurrent()
        h.controller.clearConversation()
        runCurrent()
        h.controller.submitText("tres")
        runCurrent()
        val ids = h.chat.requests.map { it.first.sessionId }
        assertEquals(ids[0], ids[1])
        assertNotEquals(ids[1], ids[2])
    }

    @Test
    fun `ferramentas desligadas - sem tools, modelo da Conexao e prompt antigo mesmo bloqueado`() = runTest {
        val tools = FakeAgentTools()
        val h = Harness(this, agentTools = tools)
        h.settings = AppSettings(
            baseUrl = "http://llm.local",
            model = "gpt",
            systemPrompt = "Seja breve.",
            agent = com.tiago.androidassistant.data.AgentSettings(enabled = false),
        )
        h.locked = true
        h.controller.submitText("oi")
        runCurrent()
        val config = h.chat.requests.single().first
        assertEquals("gpt", config.model)
        assertEquals(VoiceSystemPrompt.compose("Seja breve."), config.systemPrompt)
        assertTrue(h.chat.toolsSeen.single().isEmpty())
    }

    @Test
    fun `bloqueado - escrita vira pedido de desbloqueio sem chamar o servidor nem o modelo de novo`() = runTest {
        val remote = RecordingRemoteTools()
        val h = Harness(this, agentTools = LiteLlmAgentTools(remote))
        h.locked = true
        h.lockPeriod = 7
        h.chat.events = toolCallThen(
            "não chega",
            ToolCall("c1", "ha-homeassistant__HassTurnOn", """{"name":"luz da sala"}"""),
        )
        h.controller.submitText("acende a luz")
        runCurrent()

        assertTrue("nada executado no servidor", remote.calls.isEmpty())
        assertEquals("o turno termina sem nova volta ao modelo", 1, h.chat.requests.size)
        assertEquals("Preciso que você desbloqueie o celular para ligar luz da sala.", h.controller.messages.value.last().text)
        val pending = h.controller.pendingUnlock.value!!
        assertEquals("acende a luz", pending.text)
        assertEquals("ligar luz da sala", pending.reason)
        assertEquals(7L, pending.lockPeriod)
        assertNull(h.controller.notice.value)
        val offered = h.chat.toolsSeen.first()
        assertEquals("request bloqueado só com leituras", ToolPolicy.allowedToolNames("ha", AgentMode.LOCKED), offered.filterIsInstance<ToolDefinition.Mcp>().single().allowedTools)
        assertTrue(offered.any { it is ToolDefinition.Function && it.name == ToolRegistry.REQUEST_UNLOCK })
    }

    @Test
    fun `bloqueado - leitura passa pela guarda e vai ao servidor`() = runTest {
        val remote = RecordingRemoteTools()
        val h = Harness(this, agentTools = LiteLlmAgentTools(remote))
        h.locked = true
        h.chat.events = toolCallThen("São dez horas.", ToolCall("c1", "ha-llm__GetDateTime", "{}"))
        h.controller.submitText("que horas são")
        runCurrent()
        assertEquals(listOf("ha" to "llm__GetDateTime"), remote.calls)
        assertEquals("10:00", h.chat.requests[1].second.last().content)
        assertNull(h.controller.notice.value)
    }

    @Test
    fun `limite de 4 voltas encerra com aviso`() = runTest {
        val tools = FakeAgentTools()
        val h = Harness(this, agentTools = tools)
        h.chat.events = { index, _ -> flow { emit(ChatEvent.ToolCalls(listOf(ToolCall("c$index", "ha-llm__GetDateTime", "{}")))) } }
        h.controller.submitText("loop")
        runCurrent()
        assertEquals(AssistantConfig().maxToolRounds, tools.runs.size)
        assertEquals(AssistantConfig().maxToolRounds + 1, h.chat.requests.size)
        assertEquals(AssistantController.REPLY_TOOL_LIMIT, h.controller.messages.value.last().text)
    }

    @Test
    fun `ferramenta que passa de 8 s volta como erro de tempo e o turno segue`() = runTest {
        val tools = FakeAgentTools(result = {
            kotlinx.coroutines.delay(60_000)
            ToolOutcome("tarde demais")
        })
        val h = Harness(this, agentTools = tools)
        h.chat.events = toolCallThen("Não consegui consultar agora.", ToolCall("c1", "ha-llm__GetDateTime", "{}"))
        h.controller.submitText("que horas são")
        runCurrent()
        assertEquals(1, h.chat.requests.size)
        advanceTimeBy(AssistantConfig().toolTimeoutMs + 1)
        runCurrent()
        assertEquals(ToolMessages.TIMEOUT, h.chat.requests[1].second.last().content)
        assertEquals("Não consegui consultar agora.", h.controller.messages.value.last().text)
    }

    @Test
    fun `ferramentas em paralelo e excecao vira resultado de erro`() = runTest {
        val tools = FakeAgentTools(result = { call ->
            if (call.id == "c2") throw IllegalStateException("boom")
            ToolOutcome("ok ${call.id}")
        })
        val h = Harness(this, agentTools = tools)
        h.chat.events = toolCallThen(
            "Pronto.",
            ToolCall("c1", "ha-llm__GetDateTime", "{}"),
            ToolCall("c2", "buscar_web", """{"consulta":"x"}"""),
        )
        h.controller.submitText("duas coisas")
        runCurrent()
        val sent = h.chat.requests[1].second
        assertEquals(listOf("c1", "c2"), sent.filter { it.role == ChatMessage.ROLE_TOOL }.map { it.toolCallId })
        assertEquals("ok c1", sent[2].content)
        assertTrue(sent[3].content.startsWith("Erro"))
        assertEquals("Pronto.", h.controller.messages.value.last().text)
    }

    @Test
    fun `voz - frase de espera falada so uma vez e fora do texto da resposta`() = runTest {
        val h = Harness(this, agentTools = FakeAgentTools())
        h.chat.events = { index, _ ->
            flow {
                when (index) {
                    0 -> emit(ChatEvent.ToolCalls(listOf(ToolCall("c1", "ha-llm__GetDateTime", "{}"))))
                    1 -> emit(ChatEvent.ToolCalls(listOf(ToolCall("c2", "buscar_web", """{"consulta":"x"}"""))))
                    else -> emit(ChatEvent.Text("São dez horas."))
                }
            }
        }
        h.start()
        runCurrent()
        h.speakCommand()
        runCurrent()
        assertEquals(listOf("Um momento, vou verificar.", "São dez horas."), h.synth.spoken)
        assertEquals("São dez horas.", h.controller.messages.value.last().text)
    }

    @Test
    fun `voz - texto antes da ferramenta dispensa a frase de espera e separa as voltas`() = runTest {
        val h = Harness(this, agentTools = FakeAgentTools())
        h.chat.events = { index, _ ->
            flow {
                if (index == 0) {
                    emit(ChatEvent.Text("Vou ver"))
                    emit(ChatEvent.ToolCalls(listOf(ToolCall("c1", "ha-llm__GetDateTime", "{}"))))
                } else {
                    emit(ChatEvent.Text("São dez horas."))
                }
            }
        }
        h.start()
        runCurrent()
        h.speakCommand()
        runCurrent()
        assertEquals(listOf("Vou ver", "São dez horas."), h.synth.spoken)
        // Tela (issue #80): o preâmbulo é fala intermediária, a resposta final fica sozinha na bolha.
        val items = h.controller.messages.value
        assertEquals(
            listOf(MessageKind.USER, MessageKind.INTERIM, MessageKind.ACTIONS, MessageKind.REPLY),
            items.map { it.kind },
        )
        assertEquals("Vou ver", items[1].text)
        assertEquals("São dez horas.", items.last().text)
        assertEquals("Vou ver", h.chat.requests[1].second[1].content)
        // Histórico do LLM: o mesmo texto do turno de antes (sem cartões nem frases de espera).
        h.synth.finish()
        runCurrent()
        h.chat.events = { _, _ -> flow { emit(ChatEvent.Text("ok")) } }
        advanceTimeBy(AssistantConfig().reopenMicDelayMs + 1)
        runCurrent()
        h.speakCommand()
        runCurrent()
        assertEquals(
            listOf(ChatMessage("user", "que horas são"), ChatMessage("assistant", "Vou ver\nSão dez horas."), ChatMessage("user", "que horas são")),
            h.chat.requests.last().second,
        )
    }

    @Test
    fun `voz - orcamento esgotado (422) e avisado na tela, com tom e falado`() = runTest {
        val h = Harness(this, agentTools = FakeAgentTools())
        h.chat.reply = { flow { throw LlmException.Http(422, """{"error":{"type":"budget_exceeded"}}""") } }
        h.start()
        runCurrent()
        h.speakCommand()
        runCurrent()
        assertEquals("Erro do LLM: ${LlmException.Http.BUDGET_EXCEEDED_MESSAGE}", h.controller.notice.value)
        assertEquals(1, h.cues.errors)
        assertEquals(AssistantController.SPOKEN_BUDGET_EXCEEDED, h.synth.spoken.joinToString(" "))
    }

    @Test
    fun `cancelar durante a ferramenta interrompe o turno sem crash`() = runTest {
        val gate = CompletableDeferred<Unit>()
        val tools = FakeAgentTools(result = {
            gate.await()
            ToolOutcome("nunca")
        })
        val h = Harness(this, agentTools = tools)
        h.chat.events = { index, _ ->
            flow {
                if (index == 0) {
                    emit(ChatEvent.Text("Vou ver."))
                    emit(ChatEvent.ToolCalls(listOf(ToolCall("c1", "ha-llm__GetDateTime", "{}"))))
                } else {
                    emit(ChatEvent.Text("não chega"))
                }
            }
        }
        h.controller.submitText("que horas são")
        runCurrent()
        assertEquals(1, tools.runs.size)
        h.controller.cancelTurn()
        runCurrent()
        assertEquals(1, h.chat.requests.size)
        val items = h.controller.messages.value
        assertEquals(listOf(MessageKind.USER, MessageKind.INTERIM, MessageKind.ACTIONS), items.map { it.kind })
        assertEquals("Vou ver.", items[1].text)
        assertEquals("o cartão aberto fecha como interrompido", listOf(ToolActivityState.INTERRUPTED), items[2].actions.map { it.state })
        assertEquals(AssistantState.Stopped, h.state)
    }

    // ------------------------------------------------------------ desbloqueio e confirmação (ADR 0026)

    /** Como [toolCallThen], contando a partir do próximo pedido ao modelo (turnos seguintes). */
    private fun nextToolCallThen(h: Harness, answer: String, vararg calls: ToolCall): (Int, List<ChatMessage>) -> Flow<ChatEvent> {
        val first = h.chat.requests.size
        return { index, _ -> flow { if (index == first) emit(ChatEvent.ToolCalls(calls.toList())) else emit(ChatEvent.Text(answer)) } }
    }

    /** Turno bloqueado que pede desbloqueio por `solicitar_desbloqueio`; deixa o pedido pendente. */
    private fun TestScope.lockedRequest(h: Harness, text: String = "abre a garagem") {
        h.locked = true
        h.lockPeriod = 3
        h.chat.events = { index, _ ->
            flow {
                if (index == 0) {
                    emit(ChatEvent.ToolCalls(listOf(ToolCall("u1", ToolRegistry.REQUEST_UNLOCK, """{"motivo":"abrir a garagem"}"""))))
                } else {
                    emit(ChatEvent.ToolCalls(listOf(ToolCall("g1", "ha-homeassistant__abrir_garagem", "{}"))))
                }
            }
        }
        h.controller.submitText(text)
        runCurrent()
    }

    @Test
    fun `solicitar_desbloqueio fala a frase e guarda o pedido pendente com prazo e periodo`() = runTest {
        val remote = RecordingRemoteTools()
        val h = Harness(this, agentTools = LiteLlmAgentTools(remote))
        lockedRequest(h)
        assertEquals(1, h.chat.requests.size)
        assertEquals("leve", h.chat.requests[0].first.model)
        assertTrue(h.chat.requests[0].first.systemPrompt!!.contains(VoiceSystemPrompt.LOCKED_REQUEST_UNLOCK))
        assertEquals("Preciso que você desbloqueie o celular para abrir a garagem.", h.controller.messages.value.last().text)
        val pending = h.controller.pendingUnlock.value!!
        assertEquals("abre a garagem", pending.text)
        assertEquals("abrir a garagem", pending.reason)
        assertEquals(3L, pending.lockPeriod)
        assertEquals(AssistantConfig().pendingUnlockTtlMs, pending.expiresAtMs - pending.createdAtMs)
        assertTrue(remote.calls.isEmpty())
    }

    @Test
    fun `desbloqueio retoma o texto original desbloqueado e dispensa a confirmacao so desse pedido`() = runTest {
        val remote = RecordingRemoteTools()
        val h = Harness(this, agentTools = LiteLlmAgentTools(remote))
        lockedRequest(h)

        h.locked = false
        h.lockPeriod = 4 // o ACTION_USER_PRESENT encerra o período
        h.chat.events = nextToolCallThen(h, "Pronto, abri a garagem.", ToolCall("g1", "ha-homeassistant__abrir_garagem", "{}"))
        h.controller.onDeviceUnlocked(UnlockSource.USER_PRESENT)
        runCurrent()

        assertNull(h.controller.pendingUnlock.value)
        val (config, messages) = h.chat.requests[1]
        assertEquals("modelo da Conexão (desbloqueado)", "modelo", config.model)
        assertTrue(config.systemPrompt!!.contains(VoiceSystemPrompt.RESUMED_AFTER_UNLOCK))
        assertEquals(ChatMessage("user", "abre a garagem"), messages.last())
        assertTrue(
            "a troca bloqueada segue no contexto desbloqueado",
            messages.contains(ChatMessage("assistant", "Preciso que você desbloqueie o celular para abrir a garagem.")),
        )
        assertEquals("sensível sem confirmação extra", listOf("ha" to "homeassistant__abrir_garagem"), remote.calls)
        assertFalse(h.controller.state.value is AssistantState.Confirming)
        assertEquals("Pronto, abri a garagem.", h.controller.messages.value.last().text)
        assertTrue(h.chat.toolsSeen[1].filterIsInstance<ToolDefinition.Mcp>().single().allowedTools.isEmpty())

        h.synth.finish()
        runCurrent()
        assertEquals(AssistantState.Stopped, h.state)

        // Pedido novo depois do desbloqueio: a dispensa não vale mais (pede confirmação).
        h.chat.events = nextToolCallThen(h, "não chega", ToolCall("g2", "ha-homeassistant__abrir_garagem", "{}"))
        h.controller.submitText("abre a garagem de novo")
        runCurrent()
        assertTrue(h.controller.messages.value.last().text.contains("Posso executar o comando abrir garagem?"))
        assertEquals(AssistantState.Confirming(), h.state.let { advanceTimeBy(AssistantConfig().reopenMicDelayMs + 1); runCurrent(); h.state })
        assertEquals(1, remote.calls.size)
        // Microfone sem áudio: o prazo do relógio encerra a janela (silêncio = não).
        advanceTimeBy(AssistantConfig().confirmWindowMs + AssistantConfig().confirmMaxAnswerMs + 1_100)
        runCurrent()
        assertEquals("silêncio = não", 1, remote.calls.size)
        assertTrue(h.controller.messages.value.last().text.endsWith(AssistantController.REPLY_NOT_CONFIRMED))
    }

    @Test
    fun `callback do painel e USER_PRESENT do mesmo desbloqueio retomam uma vez so`() = runTest {
        val h = Harness(this, agentTools = LiteLlmAgentTools(RecordingRemoteTools()))
        lockedRequest(h)
        h.locked = false
        h.chat.events = { _, _ -> flow { emit(ChatEvent.Text("Feito.")) } }
        h.controller.onDeviceUnlocked(UnlockSource.KEYGUARD_CALLBACK) // ainda no mesmo período
        h.lockPeriod = 4
        h.controller.onDeviceUnlocked(UnlockSource.USER_PRESENT)
        runCurrent()
        assertEquals(2, h.chat.requests.size)
    }

    @Test
    fun `pedido pendente expira em 2 minutos com aviso e o desbloqueio depois nao retoma`() = runTest {
        val h = Harness(this, agentTools = LiteLlmAgentTools(RecordingRemoteTools()))
        lockedRequest(h)
        advanceTimeBy(AssistantConfig().pendingUnlockTtlMs - 1)
        runCurrent()
        assertNotNull(h.controller.pendingUnlock.value)
        advanceTimeBy(2)
        runCurrent()
        assertNull(h.controller.pendingUnlock.value)
        assertEquals(AssistantController.NOTICE_UNLOCK_EXPIRED, h.controller.notice.value)
        h.locked = false
        h.lockPeriod = 4
        h.controller.onDeviceUnlocked(UnlockSource.USER_PRESENT)
        runCurrent()
        assertEquals(1, h.chat.requests.size)
        assertTrue(h.synth.spoken.isEmpty())
    }

    @Test
    fun `tela apagada descarta o pendente e outro periodo de bloqueio nao vale`() = runTest {
        val h = Harness(this, agentTools = LiteLlmAgentTools(RecordingRemoteTools()))
        lockedRequest(h)
        h.controller.onScreenOff()
        runCurrent()
        assertNull(h.controller.pendingUnlock.value)
        assertEquals(AssistantController.NOTICE_UNLOCK_DISCARDED, h.controller.notice.value)

        lockedRequest(h)
        h.locked = false
        h.lockPeriod = 5 // apagou e desbloqueou sem o aviso de tela apagada: dois períodos depois
        h.controller.onDeviceUnlocked(UnlockSource.USER_PRESENT)
        runCurrent()
        assertNull(h.controller.pendingUnlock.value)
        assertEquals(AssistantController.NOTICE_UNLOCK_DISCARDED, h.controller.notice.value)
        assertEquals(2, h.chat.requests.size)
    }

    @Test
    fun `desbloqueio cancelado de pedido digitado so mostra tudo bem e descarta`() = runTest {
        val h = Harness(this, agentTools = LiteLlmAgentTools(RecordingRemoteTools()))
        h.synth.autoFinish = true
        lockedRequest(h)
        h.controller.onUnlockCancelled()
        runCurrent()
        assertNull(h.controller.pendingUnlock.value)
        assertTrue("pedido digitado não fala (ADR 0031)", h.synth.spoken.isEmpty())
        assertEquals("nem pede o foco", 0, h.focus.acquires)
        assertEquals(AssistantController.REPLY_UNLOCK_CANCELLED, h.controller.messages.value.last().text)
        assertFalse(h.focus.held)
        // Um desbloqueio depois não retoma nada.
        h.locked = false
        h.lockPeriod = 4
        h.controller.onDeviceUnlocked(UnlockSource.USER_PRESENT)
        runCurrent()
        assertEquals(1, h.chat.requests.size)
    }

    @Test
    fun `pedido novo descarta o pendente antigo e retomada sem desbloqueio real nao roda`() = runTest {
        val h = Harness(this, agentTools = LiteLlmAgentTools(RecordingRemoteTools()))
        lockedRequest(h)
        h.chat.events = { _, _ -> flow { emit(ChatEvent.Text("São dez horas.")) } }
        h.controller.submitText("que horas são")
        runCurrent()
        assertNull(h.controller.pendingUnlock.value)

        lockedRequest(h)
        h.lockPeriod = 4 // aviso chegou, mas o aparelho segue constando bloqueado
        h.controller.onDeviceUnlocked(UnlockSource.USER_PRESENT)
        advanceTimeBy(AssistantConfig().unlockSettleMs + 200)
        runCurrent()
        assertEquals(AssistantController.NOTICE_UNLOCK_NOT_CONFIRMED, h.controller.notice.value)
        assertEquals(3, h.chat.requests.size)
    }

    @Test
    fun `keyguard saindo - espera o aparelho constar desbloqueado antes de retomar`() = runTest {
        val h = Harness(this, agentTools = LiteLlmAgentTools(RecordingRemoteTools()))
        lockedRequest(h)
        h.lockPeriod = 4
        h.chat.events = { _, _ -> flow { emit(ChatEvent.Text("Feito.")) } }
        h.controller.onDeviceUnlocked(UnlockSource.KEYGUARD_CALLBACK)
        advanceTimeBy(500)
        runCurrent()
        assertEquals(1, h.chat.requests.size)
        h.locked = false
        advanceTimeBy(200)
        runCurrent()
        assertEquals(2, h.chat.requests.size)
        assertEquals("modelo", h.chat.requests[1].first.model)
    }

    @Test
    fun `escuta continua - desbloqueio retoma com voz pela sessao`() = runTest {
        val remote = RecordingRemoteTools()
        val h = Harness(this, agentTools = LiteLlmAgentTools(remote))
        h.locked = true
        h.lockPeriod = 3
        h.chat.events = { _, _ -> flow { emit(ChatEvent.ToolCalls(listOf(ToolCall("u1", ToolRegistry.REQUEST_UNLOCK, """{"motivo":"abrir a garagem"}""")))) } }
        h.start()
        runCurrent()
        h.speakCommand()
        runCurrent()
        assertEquals(listOf("Preciso que você desbloqueie o celular para abrir a garagem."), h.synth.spoken)
        assertNull("pendente só depois da frase falada", h.controller.pendingUnlock.value)
        h.synth.finish()
        runCurrent()
        assertNotNull(h.controller.pendingUnlock.value)
        advanceTimeBy(AssistantConfig().reopenMicDelayMs + 1)
        runCurrent()
        assertEquals(AssistantState.Listening, h.state)

        h.locked = false
        h.lockPeriod = 4
        h.chat.events = nextToolCallThen(h, "Abri a garagem.", ToolCall("g1", "ha-homeassistant__abrir_garagem", "{}"))
        h.controller.onDeviceUnlocked(UnlockSource.USER_PRESENT)
        runCurrent()
        assertEquals(listOf("ha" to "homeassistant__abrir_garagem"), remote.calls)
        assertEquals("Abri a garagem.", h.synth.spoken.last())
        assertEquals("que horas são", h.chat.requests.last().second.last { it.role == "user" }.content)
        assertTrue(h.surfaceShows >= 2)
    }

    @Test
    fun `invocacao bloqueada - sessao termina e a retomada roda sem sessao com voz`() = runTest {
        val h = Harness(this, agentTools = LiteLlmAgentTools(RecordingRemoteTools()))
        h.locked = true
        h.lockPeriod = 3
        h.chat.events = { _, _ -> flow { emit(ChatEvent.ToolCalls(listOf(ToolCall("u1", ToolRegistry.REQUEST_UNLOCK, """{"motivo":"ligar a luz"}""")))) } }
        h.controller.invoke(onSessionEnd = { h.sessionEnds++ })
        runCurrent()
        h.mic.emit(SPEECH, times = 3)
        h.mic.emit(SILENCE, times = 2)
        runCurrent()
        h.synth.finish()
        runCurrent()
        assertEquals(1, h.sessionEnds)
        assertNotNull(h.controller.pendingUnlock.value)

        h.locked = false
        h.lockPeriod = 4
        h.chat.events = { _, _ -> flow { emit(ChatEvent.Text("Luz acesa.")) } }
        h.controller.onDeviceUnlocked(UnlockSource.KEYGUARD_CALLBACK)
        runCurrent()
        assertEquals("Luz acesa.", h.synth.spoken.last())
        assertTrue(h.focus.held)
        h.synth.finish()
        runCurrent()
        assertFalse(h.focus.held)
        assertFalse(h.wakeLock.held)
        assertEquals(AssistantState.Stopped, h.state)
        assertFalse("retomada não abre microfone", h.mic.isOpen)
    }

    /** Sessão de voz desbloqueada com a guarda real: o modelo pede o script sensível e depois responde. */
    private fun TestScope.sensitiveVoiceTurn(h: Harness, answer: String) {
        h.chat.events = toolCallThen("Pronto, abri.", ToolCall("g1", "ha-homeassistant__abrir_garagem", "{}"))
        h.start()
        runCurrent()
        h.speakCommand()
        runCurrent()
        assertEquals(listOf("Posso executar o comando abrir garagem?", "Diga sim ou não."), h.synth.spoken)
        assertFalse("microfone fechado enquanto fala a pergunta", h.mic.isOpen)
        h.synth.finish()
        runCurrent()
        assertFalse("espera a cauda do TTS", h.mic.isOpen)
        advanceTimeBy(AssistantConfig().reopenMicDelayMs + 1)
        runCurrent()
        assertTrue(h.mic.isOpen)
        assertEquals(AssistantState.Confirming(), h.state)
        assertEquals("bipe ao reabrir", 2, h.cues.wakes)
        assertEquals("pergunta sem \"recebendo…\"", MessageStatus.DONE, h.controller.messages.value.last().status)
        h.recognizer.result = answer
        h.mic.emit(SPEECH, times = 3)
        h.mic.emit(SILENCE, times = 2)
        runCurrent()
    }

    @Test
    fun `confirmacao por voz - sim executa a volta e o modelo responde`() = runTest {
        val remote = RecordingRemoteTools()
        val h = Harness(this, agentTools = LiteLlmAgentTools(remote))
        sensitiveVoiceTurn(h, "Sim, pode.")
        assertEquals(listOf("ha" to "homeassistant__abrir_garagem"), remote.calls)
        assertEquals("Pronto, abri.", h.synth.spoken.last())
        val items = h.controller.messages.value
        assertEquals(
            listOf(MessageKind.USER, MessageKind.ACTIONS, MessageKind.INTERIM, MessageKind.REPLY),
            items.map { it.kind },
        )
        assertEquals("Posso executar o comando abrir garagem? Diga sim ou não.", items[2].text)
        assertEquals(listOf(ToolActivity("Executar o comando abrir garagem", ToolActivityState.DONE)), items[1].actions)
        assertEquals("Pronto, abri.", items.last().text)
        assertEquals("sim/não reconhecido pelo Whisper do aparelho", 1, h.localRecognizerLoads)
        assertEquals(2, h.chat.requests.size)
        assertEquals(ChatMessage.ROLE_TOOL, h.chat.requests[1].second.last().role)
        h.synth.finish()
        runCurrent()
        assertEquals(MessageStatus.DONE, h.controller.messages.value.last().status)
    }

    @Test
    fun `confirmacao por voz - nao, ambiguo e eco nao executam`() = runTest {
        for (answer in listOf("Não.", "sim não", "Posso executar o comando abrir garagem? Diga sim ou não.", "Diga sim ou não", "Obrigado.")) {
            val remote = RecordingRemoteTools()
            val h = Harness(this, agentTools = LiteLlmAgentTools(remote))
            sensitiveVoiceTurn(h, answer)
            assertTrue(answer, remote.calls.isEmpty())
            assertEquals(answer, AssistantController.REPLY_NOT_CONFIRMED, h.synth.spoken.last())
            assertEquals(answer, 1, h.chat.requests.size)
            h.controller.stop()
            runCurrent()
        }
    }

    @Test
    fun `confirmacao por voz - silencio na janela de 5 s conta como nao`() = runTest {
        val remote = RecordingRemoteTools()
        val h = Harness(this, agentTools = LiteLlmAgentTools(remote))
        h.chat.events = toolCallThen("não chega", ToolCall("g1", "ha-homeassistant__abrir_garagem", "{}"))
        h.start()
        runCurrent()
        h.speakCommand()
        runCurrent()
        h.synth.finish()
        advanceTimeBy(AssistantConfig().reopenMicDelayMs + 1)
        runCurrent()
        h.mic.emit(SILENCE, times = 49)
        runCurrent()
        assertTrue(h.state is AssistantState.Confirming)
        h.mic.emit(SILENCE, times = 2)
        runCurrent()
        assertTrue(remote.calls.isEmpty())
        assertEquals(AssistantController.REPLY_NOT_CONFIRMED, h.synth.spoken.last())
        assertEquals("só o comando foi transcrito", 1, h.recognizer.inputs.size)
    }

    @Test
    fun `desbloqueado - reversivel executa direto e leitura privada tambem`() = runTest {
        val remote = RecordingRemoteTools()
        val h = Harness(this, agentTools = LiteLlmAgentTools(remote))
        h.chat.events = toolCallThen(
            "Feito.",
            ToolCall("c1", "ha-homeassistant__HassTurnOn", """{"name":"Luz da sala","domain":["light"]}"""),
            ToolCall("c2", "ha-todo_get_items", "{}"),
        )
        h.controller.submitText("acende a luz e lê a lista")
        runCurrent()
        assertEquals(listOf("ha" to "homeassistant__HassTurnOn", "ha" to "todo_get_items"), remote.calls)
        assertEquals("Feito.", h.controller.messages.value.last().text)
        assertNull(h.controller.pendingUnlock.value)
    }

    @Test
    fun `bloqueado com escrita reversivel ligada - luz executa e fechadura pede desbloqueio`() = runTest {
        val remote = RecordingRemoteTools()
        val h = Harness(this, agentTools = LiteLlmAgentTools(remote))
        h.settings = h.settings.copy(agent = com.tiago.androidassistant.data.AgentSettings(lockedReversibleWrites = true))
        h.locked = true
        h.chat.events = toolCallThen("Luz acesa.", ToolCall("c1", "ha-homeassistant__HassTurnOn", """{"name":"Luz","domain":["light"]}"""))
        h.controller.submitText("acende a luz")
        runCurrent()
        assertEquals(listOf("ha" to "homeassistant__HassTurnOn"), remote.calls)
        assertTrue(h.chat.requests[0].first.systemPrompt!!.contains(VoiceSystemPrompt.MODE_LOCKED_WRITES))
        assertTrue("ha-homeassistant__HassTurnOn" in h.chat.toolsSeen[0].filterIsInstance<ToolDefinition.Mcp>().single().allowedTools)

        h.chat.events = nextToolCallThen(h, "não chega", ToolCall("c2", "ha-homeassistant__HassTurnOff", """{"name":"Porta","domain":["lock"]}"""))
        h.controller.submitText("destranca a porta")
        runCurrent()
        assertEquals(1, remote.calls.size)
        assertEquals("destrancar Porta", h.controller.pendingUnlock.value?.reason)
    }

    @Test
    fun `texto sem sessao - confirmacao abre o microfone so na janela`() = runTest {
        val remote = RecordingRemoteTools()
        val h = Harness(this, agentTools = LiteLlmAgentTools(remote))
        h.chat.events = toolCallThen("Pronto.", ToolCall("g1", "ha-homeassistant__abrir_garagem", "{}"))
        h.controller.submitText("abre a garagem")
        runCurrent()
        assertFalse(h.mic.isOpen)
        advanceTimeBy(AssistantConfig().reopenMicDelayMs + 1)
        runCurrent()
        assertTrue(h.mic.isOpen)
        assertEquals(AssistantState.Confirming(), h.state)
        assertEquals("sem voz, sem bipe", 0, h.cues.wakes)
        h.recognizer.result = "sim"
        h.mic.emit(SPEECH, times = 3)
        h.mic.emit(SILENCE, times = 2)
        runCurrent()
        assertFalse(h.mic.isOpen)
        assertEquals(1, remote.calls.size)
        assertEquals(AssistantState.Stopped, h.state)
        assertTrue(h.controller.messages.value.last().text.endsWith("Pronto."))
    }

    @Test
    fun `sem foco de audio na sessao a confirmacao nao abre o microfone e cancela`() = runTest {
        val remote = RecordingRemoteTools()
        val h = Harness(this, agentTools = LiteLlmAgentTools(remote))
        h.focus.grant = false
        h.chat.events = toolCallThen("não chega", ToolCall("g1", "ha-homeassistant__abrir_garagem", "{}"))
        h.start()
        runCurrent()
        h.speakCommand()
        runCurrent()
        assertTrue(remote.calls.isEmpty())
        assertTrue(h.controller.messages.value.last().text.endsWith(AssistantController.REPLY_NOT_CONFIRMED))
        assertEquals(0, h.localRecognizerLoads)
    }

    @Test
    fun `microfone que falha na confirmacao conta como nao`() = runTest {
        val remote = RecordingRemoteTools()
        val h = Harness(this, agentTools = LiteLlmAgentTools(remote))
        h.chat.events = toolCallThen("não chega", ToolCall("g1", "ha-homeassistant__abrir_garagem", "{}"))
        h.mic.failNextStart = "sem permissão"
        h.controller.submitText("abre a garagem")
        runCurrent()
        advanceTimeBy(AssistantConfig().reopenMicDelayMs + 1)
        runCurrent()
        assertTrue(remote.calls.isEmpty())
        assertTrue(h.controller.messages.value.last().text.endsWith(AssistantController.REPLY_NOT_CONFIRMED))
        assertEquals(AssistantState.Stopped, h.state)
    }

    @Test
    fun `cancelar durante a confirmacao interrompe sem executar`() = runTest {
        val remote = RecordingRemoteTools()
        val h = Harness(this, agentTools = LiteLlmAgentTools(remote))
        h.chat.events = toolCallThen("não chega", ToolCall("g1", "ha-homeassistant__abrir_garagem", "{}"))
        h.start()
        runCurrent()
        h.speakCommand()
        runCurrent()
        h.synth.finish()
        advanceTimeBy(AssistantConfig().reopenMicDelayMs + 1)
        runCurrent()
        assertTrue(h.state is AssistantState.Confirming)
        assertEquals(
            listOf(ToolActivityState.AWAITING_CONFIRMATION),
            h.controller.messages.value.single { it.kind == MessageKind.ACTIONS }.actions.map { it.state },
        )
        h.controller.cancelTurn()
        runCurrent()
        assertTrue(remote.calls.isEmpty())
        val card = h.controller.messages.value.single { it.kind == MessageKind.ACTIONS }
        assertEquals(listOf(ToolActivityState.INTERRUPTED), card.actions.map { it.state })
        assertEquals("a pergunta falada continua na caixa dela", MessageKind.INTERIM, h.controller.messages.value.last().kind)
    }

    // ------------------------------------------------------------ transparência do modo agêntico (issue #80)

    @Test
    fun `transparencia - frase de espera, cartoes por volta e resposta final em itens separados`() = runTest {
        val h = Harness(this, agentTools = FakeAgentTools())
        h.chat.events = { index, _ ->
            flow {
                when (index) {
                    0 -> emit(ChatEvent.ToolCalls(listOf(ToolCall("c1", "ha-llm__GetDateTime", "{}"))))
                    1 -> emit(ChatEvent.ToolCalls(listOf(ToolCall("c2", "buscar_web", """{"consulta":"x"}"""))))
                    else -> emit(ChatEvent.Text("São dez horas."))
                }
            }
        }
        h.start()
        runCurrent()
        h.speakCommand()
        runCurrent()
        val items = h.controller.messages.value
        assertEquals(
            listOf(MessageKind.USER, MessageKind.INTERIM, MessageKind.ACTIONS, MessageKind.ACTIONS, MessageKind.REPLY),
            items.map { it.kind },
        )
        assertEquals("a caixa mostra o que foi falado", "Um momento, vou verificar.", items[1].text)
        assertEquals(listOf(ToolActivityState.DONE), items[2].actions.map { it.state })
        assertEquals(listOf(ToolActivity("Pesquisar na web", ToolActivityState.DONE)), items[3].actions)
        assertEquals("São dez horas.", items[4].text)
        assertEquals(listOf("Um momento, vou verificar.", "São dez horas."), h.synth.spoken)
    }

    @Test
    fun `transparencia - sem voz nao inventa fala intermediaria e o cartao mostra a acao em curso`() = runTest {
        val gate = CompletableDeferred<Unit>()
        val tools = FakeAgentTools(result = {
            gate.await()
            ToolOutcome("10:00")
        })
        val h = Harness(this, agentTools = tools)
        h.chat.events = toolCallThen("São dez horas.", ToolCall("c1", "buscar_web", """{"consulta":"x"}"""))
        h.controller.submitText("que horas são")
        runCurrent()
        val running = h.controller.messages.value
        assertEquals(listOf(MessageKind.USER, MessageKind.ACTIONS), running.map { it.kind })
        assertEquals(listOf(ToolActivityState.RUNNING), running[1].actions.map { it.state })
        gate.complete(Unit)
        runCurrent()
        val done = h.controller.messages.value
        assertEquals(listOf(MessageKind.USER, MessageKind.ACTIONS, MessageKind.REPLY), done.map { it.kind })
        assertEquals(listOf(ToolActivityState.DONE), done[1].actions.map { it.state })
        assertEquals(MessageStatus.DONE, done.last().status)
    }

    @Test
    fun `transparencia - desfechos do cartao - tempo esgotado, falha e recusa da guarda`() = runTest {
        val remote = RecordingRemoteTools()
        val tools = FakeAgentTools(result = { call ->
            when (call.id) {
                "c1" -> {
                    kotlinx.coroutines.delay(60_000)
                    ToolOutcome("tarde")
                }
                "c2" -> throw IllegalStateException("boom")
                else -> ToolOutcome("ok")
            }
        })
        val h = Harness(this, agentTools = tools)
        h.chat.events = toolCallThen(
            "Fiz o que deu.",
            ToolCall("c1", "ha-llm__GetDateTime", "{}"),
            ToolCall("c2", "buscar_web", """{"consulta":"x"}"""),
            ToolCall("c3", "buscar_web", """{"consulta":"y"}"""),
        )
        h.controller.submitText("três coisas")
        runCurrent()
        advanceTimeBy(AssistantConfig().toolTimeoutMs + 1)
        runCurrent()
        val card = h.controller.messages.value.single { it.kind == MessageKind.ACTIONS }
        assertEquals(
            listOf(ToolActivityState.TIMED_OUT, ToolActivityState.FAILED, ToolActivityState.DONE),
            card.actions.map { it.state },
        )

        // Guarda real: ferramenta não oferecida é recusada pelo app.
        val guarded = Harness(this, agentTools = LiteLlmAgentTools(remote))
        guarded.chat.events = toolCallThen("Não consegui.", ToolCall("x1", "inventada", "{}"))
        guarded.controller.submitText("faz algo")
        runCurrent()
        val denied = guarded.controller.messages.value.single { it.kind == MessageKind.ACTIONS }
        assertEquals(listOf(ToolActivity("Usar uma ferramenta não oferecida", ToolActivityState.DENIED)), denied.actions)
        assertTrue(remote.calls.isEmpty())
    }

    @Test
    fun `transparencia - cartao nunca mostra JSON, consulta da busca nem resultado`() = runTest {
        val tools = FakeAgentTools(result = { ToolOutcome("Rua Secreta 123, apto 45") })
        val h = Harness(this, agentTools = tools)
        h.chat.events = toolCallThen(
            "Achei.",
            ToolCall("c1", "buscar_web", """{"consulta":"meu exame de sangue 2026"}"""),
        )
        h.controller.submitText("procura meu exame")
        runCurrent()
        val shown = h.controller.messages.value.filter { it.kind != MessageKind.USER }
        val text = shown.joinToString(" ") { it.text + " " + it.actions.joinToString { a -> a.label } }
        assertFalse(text.contains("exame de sangue"))
        assertFalse(text.contains("{"))
        assertFalse(text.contains("Rua Secreta"))
        assertEquals(listOf(ToolActivity("Pesquisar na web", ToolActivityState.DONE)), shown.single { it.kind == MessageKind.ACTIONS }.actions)
        assertEquals(1, tools.runs.size)
    }

    @Test
    fun `transparencia - confirmacao recusada fecha o cartao como nao autorizado e a frase final fica na resposta`() = runTest {
        val remote = RecordingRemoteTools()
        val h = Harness(this, agentTools = LiteLlmAgentTools(remote))
        sensitiveVoiceTurn(h, "Não.")
        h.synth.finish()
        runCurrent()
        val items = h.controller.messages.value
        assertEquals(
            listOf(MessageKind.USER, MessageKind.ACTIONS, MessageKind.INTERIM, MessageKind.REPLY),
            items.map { it.kind },
        )
        assertEquals(listOf(ToolActivity("Executar o comando abrir garagem", ToolActivityState.DECLINED)), items[1].actions)
        assertEquals(AssistantController.REPLY_NOT_CONFIRMED, items.last().text)
        assertTrue(remote.calls.isEmpty())
    }

    @Test
    fun `transparencia - pedido que espera desbloqueio - cartao aguardando e desfechos ao resolver`() = runTest {
        val remote = RecordingRemoteTools()
        fun card(h: Harness) = h.controller.messages.value.first { it.kind == MessageKind.ACTIONS }.actions.single()

        // Cancelado no painel: não autorizado.
        val cancelled = Harness(this, agentTools = LiteLlmAgentTools(remote))
        lockedRequest(cancelled)
        assertEquals(ToolActivity("Pedir o desbloqueio do celular", ToolActivityState.AWAITING_UNLOCK), card(cancelled))
        assertEquals("a frase do desbloqueio é a resposta do turno", MessageKind.REPLY, cancelled.controller.messages.value.last().kind)
        cancelled.controller.onUnlockCancelled()
        runCurrent()
        assertEquals(ToolActivityState.DECLINED, card(cancelled).state)

        // Prazo acabou: tempo esgotado.
        val expired = Harness(this, agentTools = LiteLlmAgentTools(remote))
        lockedRequest(expired)
        advanceTimeBy(AssistantConfig().pendingUnlockTtlMs + 1)
        runCurrent()
        assertEquals(ToolActivityState.TIMED_OUT, card(expired).state)

        // Tela apagada: interrompido.
        val screenOff = Harness(this, agentTools = LiteLlmAgentTools(remote))
        lockedRequest(screenOff)
        screenOff.controller.onScreenOff()
        runCurrent()
        assertEquals(ToolActivityState.INTERRUPTED, card(screenOff).state)

        // Desbloqueou: o pedido segue num turno novo.
        val unlocked = Harness(this, agentTools = LiteLlmAgentTools(remote))
        lockedRequest(unlocked)
        unlocked.locked = false
        unlocked.chat.events = { _, _ -> flow { emit(ChatEvent.Text("Pronto.")) } }
        unlocked.controller.onDeviceUnlocked(UnlockSource.KEYGUARD_CALLBACK)
        runCurrent()
        assertEquals(ToolActivityState.UNLOCKED, card(unlocked).state)
    }

    @Test
    fun `transparencia - historico do LLM so com pedido e texto do turno`() = runTest {
        val h = Harness(this, agentTools = FakeAgentTools())
        h.chat.events = { index, _ ->
            flow {
                when (index) {
                    0 -> emit(ChatEvent.ToolCalls(listOf(ToolCall("c1", "buscar_web", """{"consulta":"x"}"""))))
                    1 -> emit(ChatEvent.Text("São dez horas."))
                    else -> emit(ChatEvent.Text("ok"))
                }
            }
        }
        h.start()
        runCurrent()
        h.speakCommand()
        runCurrent()
        h.synth.finish()
        advanceTimeBy(AssistantConfig().reopenMicDelayMs + 1)
        runCurrent()
        h.speakCommand()
        runCurrent()
        val context = h.chat.requests.last().second
        assertEquals(
            "sem frase de espera, cartões ou resultado de ferramenta no contexto do turno seguinte",
            listOf(ChatMessage("user", "que horas são"), ChatMessage("assistant", "São dez horas."), ChatMessage("user", "que horas são")),
            context,
        )
    }

    @Test
    fun `transparencia - orcamento esgotado falado aparece como fala intermediaria`() = runTest {
        val h = Harness(this, agentTools = FakeAgentTools())
        h.chat.reply = { flow { throw LlmException.Http(422, """{"error":{"type":"budget_exceeded"}}""") } }
        h.start()
        runCurrent()
        h.speakCommand()
        runCurrent()
        val interim = h.controller.messages.value.single { it.kind == MessageKind.INTERIM }
        assertEquals(AssistantController.SPOKEN_BUDGET_EXCEEDED, interim.text)
    }

    @Test
    fun `voz do turno - o controlador abre e fecha um turno so por interacao falada`() = runTest {
        val h = Harness(this, agentTools = FakeAgentTools())
        h.chat.events = toolCallThen("São dez horas.", ToolCall("c1", "buscar_web", """{"consulta":"x"}"""))
        h.start()
        runCurrent()
        h.speakCommand()
        runCurrent()
        assertEquals("a frase de espera e a resposta saem no mesmo turno de voz", listOf("begin"), h.synth.turns)
        h.synth.finish()
        runCurrent()
        assertEquals(listOf("begin", "end"), h.synth.turns)

        val text = Harness(this)
        text.controller.submitText("oi")
        runCurrent()
        assertTrue("texto sem sessão não fala: sem turno de voz", text.synth.turns.isEmpty())
    }


    // ------------------------------------------------------------ telemetria (ADR 0029)

    /** Nenhum valor enviado à telemetria carrega texto do usuário, da resposta ou das Configurações. */
    private fun assertNoSensitiveValues(t: RecordingTelemetry, vararg forbidden: String) {
        val texts = t.allValues().filterIsInstance<String>()
        for (text in texts) {
            assertTrue("valor fora do vocabulário: $text", Regex("^[a-z0-9_]+$").matches(text))
            for (f in forbidden) assertFalse("'$f' vazou em '$text'", text.contains(f, ignoreCase = true))
        }
    }

    @Test
    fun `telemetria - turno de voz feliz gera voice_turn com captura, STT, LLM e TTS`() = runTest {
        val t = RecordingTelemetry()
        val h = Harness(this, telemetry = t)
        h.start()
        runCurrent()
        h.speakCommand()
        runCurrent()
        h.synth.finish()
        runCurrent()

        val turn = t.turns().single()
        assertEquals("wake_word", turn[Attr.TRIGGER])
        assertEquals("completed", turn[Attr.OUTCOME])
        assertEquals(SpanResult.OK, turn.status)
        assertEquals(true, turn[Attr.FOCUS_GRANTED])
        assertEquals(false, turn[Attr.LOCKED])
        assertEquals(1L, turn[Attr.LLM_REQUESTS])
        assertEquals(0L, turn[Attr.RETRY_COUNT])
        assertNotNull(turn[Attr.FIRST_TOKEN_MS])
        assertNotNull(turn[Attr.FIRST_AUDIO_MS])
        // O TTS abre junto com o stream do LLM (a fala consome os deltas): os dois se sobrepõem.
        assertEquals(setOf(SpanOp.CAPTURE, SpanOp.STT, SpanOp.LLM, SpanOp.TTS), turn.children.map { it.op }.toSet())
        assertEquals(4, turn.children.size)
        assertTrue(turn.children.all { it.status == SpanResult.OK })
        assertEquals(true, turn.one(SpanOp.CAPTURE)[Attr.SPEECH_DETECTED])
        assertEquals("on_device", turn.one(SpanOp.STT)[Attr.STT_ENGINE])
        assertEquals(false, turn.one(SpanOp.STT)[Attr.STT_FALLBACK])
        assertEquals("ok", turn.one(SpanOp.LLM)[Attr.RESULT])
        assertEquals(0L, turn.one(SpanOp.LLM)[Attr.TOOL_CALLS])
        assertNotNull(turn.one(SpanOp.TTS)[Attr.FIRST_AUDIO_MS])
        assertEquals(false, turn.one(SpanOp.TTS)[Attr.TTS_ERROR])
        val prepare = t.transactions.single { it.op == SpanOp.VOICE_PREPARE }
        assertEquals(SpanResult.OK, prepare.status)
        assertEquals(true, prepare[Attr.MODELS_DOWNLOADED])
        assertEquals(1, t.eventsOf(TelemetryEvent.SESSION_STARTED).size)
        assertTrue(t.errors.isEmpty())
        assertNoSensitiveValues(t, "que horas", "dez horas", "llm.local", "modelo", "Seja breve")
    }

    @Test
    fun `telemetria - nada ouvido fecha o turno como no_speech`() = runTest {
        val t = RecordingTelemetry()
        val h = Harness(this, telemetry = t)
        h.start()
        runCurrent()
        h.mic.emit(WAKE)
        runCurrent()
        h.mic.emit(SILENCE, times = 200)
        runCurrent()
        val turn = t.turns().single()
        assertEquals("no_speech", turn[Attr.OUTCOME])
        assertEquals(false, turn.one(SpanOp.CAPTURE)[Attr.SPEECH_DETECTED])
        assertTrue(turn.all(SpanOp.STT).isEmpty())
    }

    @Test
    fun `telemetria - HTTP 500 do LLM vira llm_failed com classe de status, sem corpo e sem erro no Sentry`() = runTest {
        val t = RecordingTelemetry()
        val h = Harness(this, telemetry = t)
        h.chat.reply = { flow { throw LlmException.Http(500, "corpo secreto sk-abc123456 http://llm.local") } }
        h.controller.submitText("pergunta privada")
        runCurrent()

        val turn = t.turns().single()
        assertEquals("text", turn[Attr.TRIGGER])
        assertEquals("llm_error", turn[Attr.OUTCOME])
        assertEquals(SpanResult.ERROR, turn.status)
        val llm = turn.one(SpanOp.LLM)
        assertEquals(SpanResult.ERROR, llm.status)
        assertEquals("http", llm[Attr.ERROR_KIND])
        assertEquals(500L, llm[Attr.HTTP_STATUS])
        assertEquals("s5xx", llm[Attr.HTTP_STATUS_CLASS])
        val failed = t.eventsOf(TelemetryEvent.LLM_FAILED).single().values
        assertEquals("s5xx", failed[Attr.HTTP_STATUS_CLASS.key])
        assertEquals(false, failed[Attr.BUDGET_EXCEEDED.key])
        assertTrue("falha esperada não vira erro", t.errors.isEmpty())
        assertNoSensitiveValues(t, "corpo", "sk-", "llm.local", "pergunta")
    }

    @Test
    fun `telemetria - ferramenta que lança erro inesperado vira erro tratado e o turno segue`() = runTest {
        val t = RecordingTelemetry()
        val tools = FakeAgentTools(result = { throw IllegalStateException("argumento secreto da luz da sala") })
        val h = Harness(this, agentTools = tools, telemetry = t)
        h.chat.events = toolCallThen("Não consegui.", ToolCall("c1", "ha-llm__GetDateTime", """{"name":"luz da sala"}"""))
        h.controller.submitText("acende a luz")
        runCurrent()

        assertEquals("Não consegui.", h.controller.messages.value.last().text)
        val turn = t.turns().single()
        assertEquals("completed", turn[Attr.OUTCOME])
        assertEquals(1L, turn[Attr.TOOL_ROUNDS])
        val tool = turn.one(SpanOp.TOOL)
        assertEquals("read", tool[Attr.TOOL_RISK])
        assertEquals("local", tool[Attr.TOOL_TARGET])
        assertEquals("allow", tool[Attr.TOOL_DECISION])
        assertEquals("error", tool[Attr.RESULT])
        assertEquals(SpanResult.ERROR, tool.status)
        assertEquals(ErrorCategory.TOOL_RUN, t.errors.single().first)
        assertEquals(1, t.eventsOf(TelemetryEvent.TOOL_FAILED).size)
        assertEquals(2, turn.all(SpanOp.LLM).size)
        assertEquals(1L, turn.all(SpanOp.LLM).first()[Attr.TOOL_CALLS])
        assertNoSensitiveValues(t, "luz", "sala", "GetDateTime", "acende")
    }

    @Test
    fun `telemetria - cancelar o turno fecha voice_turn como cancelled`() = runTest {
        val t = RecordingTelemetry()
        val h = Harness(this, telemetry = t)
        // Resposta ainda chegando (com o texto completo o turno já fechou e Parar só cala a cauda).
        h.chat.reply = {
            flow {
                emit(ChatChunk("Deixa eu ver. "))
                awaitCancellation()
            }
        }
        h.start()
        runCurrent()
        h.speakCommand()
        runCurrent()
        assertEquals(AssistantState.Speaking, h.state)
        h.controller.cancelTurn()
        runCurrent()
        val turn = t.turns().single()
        assertEquals("cancelled", turn[Attr.OUTCOME])
        assertEquals(SpanResult.CANCELLED, turn.status)
    }

    @Test
    fun `telemetria - sem configuracao o turno fecha como not_configured`() = runTest {
        val t = RecordingTelemetry()
        val h = Harness(this, telemetry = t)
        h.settings = AppSettings()
        h.controller.submitText("oi")
        runCurrent()
        assertEquals("not_configured", t.turns().single()[Attr.OUTCOME])
    }

    @Test
    fun `telemetria que lanca em tudo nao quebra o turno`() = runTest {
        val throwing = object : Telemetry {
            override fun startTransaction(op: SpanOp): TelemetrySpan = object : TelemetrySpan {
                override fun child(op: SpanOp): TelemetrySpan = error("boom")
                override fun set(attr: Attr, value: Enum<*>) = error("boom")
                override fun set(attr: Attr, value: Long) = error("boom")
                override fun set(attr: Attr, value: Boolean) = error("boom")
                override fun finish(status: SpanResult) = error("boom")
            }

            override fun event(event: TelemetryEvent, attrs: TelemetryAttrs) = error("boom")
            override fun error(category: ErrorCategory, error: Throwable) = error("boom")
        }
        val h = Harness(this, telemetry = throwing)
        h.start()
        runCurrent()
        h.speakCommand()
        runCurrent()
        assertEquals(listOf("São dez horas.", "Algo mais?"), h.synth.spoken)
        h.synth.finish()
        advanceTimeBy(AssistantConfig().reopenMicDelayMs + 1)
        runCurrent()
        assertEquals(AssistantState.Listening, h.state)
        assertEquals("São dez horas. Algo mais?", h.controller.messages.value.last().text)
        assertNull(h.controller.notice.value)
    }

    @Test
    fun `telemetria - falha do microfone na sessao vira mic_failed e session_failed, sem erro tratado`() = runTest {
        val t = RecordingTelemetry()
        val h = Harness(this, telemetry = t)
        h.start()
        runCurrent()
        h.mic.failureFlow.tryEmit("leitura falhou")
        runCurrent()
        assertTrue(h.state is AssistantState.Error)
        assertEquals("read", t.eventsOf(TelemetryEvent.MIC_FAILED).single().values[Attr.STAGE.key])
        assertEquals("microphone", t.eventsOf(TelemetryEvent.SESSION_FAILED).single().values[Attr.FAILURE_KIND.key])
        assertTrue(t.errors.isEmpty())
    }

    /** [RemoteToolClient] que só registra e responde fixo (sem rede). */
    // ------------------------------------------------------------ cauda da fala, Parar e modalidade (ADR 0031)

    /** Sessão de voz com a resposta completa e o TTS ainda falando (cauda), já de volta ao KWS. */
    private fun TestScope.voiceReplyInTail(h: Harness) {
        h.start()
        runCurrent()
        h.speakCommand()
        runCurrent()
        assertEquals(AssistantState.SpeakingListening, h.state)
        assertTrue(h.synth.isSpeaking.value)
        advanceTimeBy(AssistantConfig().reopenMicDelayMs + 1)
        runCurrent()
        assertTrue("KWS ouvindo durante a cauda", h.mic.isOpen)
        assertEquals(AssistantState.SpeakingListening, h.state)
    }

    @Test
    fun `cauda - texto completo com TTS falando aceita a wake word, cala a fala e nao duplica o turno`() = runTest {
        val h = Harness(this)
        voiceReplyInTail(h)
        val stopsBefore = h.synth.stopCalls
        h.mic.emit(WAKE)
        runCurrent()
        assertTrue("a fala anterior é calada antes de ouvir", h.synth.stopCalls > stopsBefore)
        assertFalse(h.synth.isSpeaking.value)
        advanceTimeBy(AssistantConfig().reopenMicDelayMs + 1)
        runCurrent()
        assertEquals(AssistantState.Capturing(), h.state)
        assertEquals("bipe só depois de calar a fala", 2, h.cues.wakes)
        h.recognizer.result = "e amanhã?"
        h.mic.emit(SPEECH, times = 3)
        h.mic.emit(SILENCE, times = 2)
        runCurrent()
        assertEquals("um pedido por turno", 2, h.chat.requests.size)
        assertEquals(
            listOf(
                ChatMessage("user", "que horas são"),
                ChatMessage("assistant", "São dez horas. Algo mais?"),
                ChatMessage("user", "e amanhã?"),
            ),
            h.chat.requests[1].second,
        )
        val messages = h.controller.messages.value
        assertEquals(4, messages.size)
        assertEquals("a resposta anterior fica inteira", MessageStatus.DONE, messages[1].status)
        assertEquals("São dez horas. Algo mais?", messages[1].text)
    }

    @Test
    fun `cauda - eco do TTS depois da wake word e descartado antes da captura`() = runTest {
        val h = Harness(this)
        voiceReplyInTail(h)
        h.mic.emit(WAKE)
        // Eco da fala que ainda saía do alto-falante quando a wake word disparou.
        h.mic.emit(SPEECH, times = 3)
        h.mic.emit(SILENCE, times = 2)
        runCurrent()
        advanceTimeBy(AssistantConfig().reopenMicDelayMs + 1)
        runCurrent()
        assertEquals("eco não conta como comando", AssistantState.Capturing(speechDetected = false), h.state)
        assertTrue(h.recognizer.inputs.size == 1)
        assertEquals(1, h.chat.requests.size)
    }

    @Test
    fun `cauda - resposta que cita a wake word mantem o microfone fechado ate a fala acabar`() = runTest {
        val h = Harness(this)
        h.chat.reply = { flow { emit(ChatChunk("Pode me chamar dizendo oi, Lume.")) } }
        h.start()
        runCurrent()
        h.speakCommand()
        runCurrent()
        assertEquals(AssistantState.SpeakingListening, h.state)
        val startsBefore = h.mic.starts
        advanceTimeBy(AssistantConfig().reopenMicDelayMs + 1)
        runCurrent()
        assertFalse("KWS não ouve a própria fala que cita a wake word", h.mic.isOpen)
        assertEquals(startsBefore, h.mic.starts)
        assertEquals(AssistantState.SpeakingListening, h.state)
        h.synth.finish()
        runCurrent()
        advanceTimeBy(AssistantConfig().reopenMicDelayMs + 1)
        runCurrent()
        assertTrue(h.mic.isOpen)
        assertEquals(AssistantState.Listening, h.state)
        assertFalse(h.focus.held)
        assertEquals(1, h.chat.requests.size)
    }

    @Test
    fun `cauda - texto digitado durante a fala cala o TTS e responde so na tela`() = runTest {
        val h = Harness(this)
        voiceReplyInTail(h)
        val spokenBefore = h.synth.spoken.toList()
        val acquiresBefore = h.focus.acquires
        h.controller.submitText("e amanhã?")
        runCurrent()
        assertFalse("a fala anterior parou", h.synth.isSpeaking.value)
        assertNull("aceito sem \"Aguarde\"", h.controller.notice.value)
        assertEquals(2, h.chat.requests.size)
        assertEquals(spokenBefore, h.synth.spoken)
        assertEquals("texto não pede foco", acquiresBefore, h.focus.acquires)
        assertFalse(h.focus.held)
        backToListening(h)
        assertEquals(listOf(MessageStatus.DONE, MessageStatus.DONE, MessageStatus.DONE, MessageStatus.DONE), h.controller.messages.value.map { it.status })
    }

    @Test
    fun `Parar na cauda cala a fala, mantem a resposta DONE no historico e volta a escutar`() = runTest {
        val h = Harness(this)
        voiceReplyInTail(h)
        h.controller.cancelTurn()
        runCurrent()
        assertFalse(h.synth.isSpeaking.value)
        assertEquals(AssistantState.Listening, h.state)
        assertTrue(h.mic.isOpen)
        assertFalse(h.focus.held)
        assertNull("parar não é erro", h.controller.notice.value)
        assertEquals(0, h.cues.errors)
        val last = h.controller.messages.value.last()
        assertEquals(MessageStatus.DONE, last.status)
        assertEquals("São dez horas. Algo mais?", last.text)
        h.synth.autoFinish = true
        h.recognizer.result = "e amanhã?"
        h.speakCommand()
        runCurrent()
        assertEquals("resposta inteira no contexto", 3, h.chat.requests[1].second.size)
    }

    @Test
    fun `Parar pensando interrompe o turno e marca a resposta parcial`() = runTest {
        val h = Harness(this)
        h.chat.reply = {
            flow {
                emit(ChatChunk("Deixa eu "))
                awaitCancellation()
            }
        }
        h.start()
        runCurrent()
        h.speakCommand()
        runCurrent()
        assertTrue(h.state == AssistantState.Thinking || h.state == AssistantState.Speaking)
        h.controller.cancelTurn()
        runCurrent()
        assertEquals(MessageStatus.INTERRUPTED, h.controller.messages.value.last().status)
        backToListening(h)
        assertEquals(1, h.chat.requests.size)
    }

    @Test
    fun `texto enviado durante o turno interrompe e substitui, sem duplicar turno`() = runTest {
        val h = Harness(this)
        var first = true
        h.chat.reply = {
            if (first) {
                first = false
                flow<ChatChunk> {
                    try {
                        awaitCancellation()
                    } finally {
                        h.chat.cancelled = true
                    }
                }
            } else {
                flow { emit(ChatChunk("Em Paris são 14h.")) }
            }
        }
        h.start()
        runCurrent()
        h.speakCommand()
        runCurrent()
        assertEquals(AssistantState.Thinking, h.state)
        h.controller.submitText("e em Paris?")
        runCurrent()
        assertTrue("turno anterior cancelado", h.chat.cancelled)
        advanceTimeBy(AssistantConfig().reopenMicDelayMs + 1)
        runCurrent()
        assertNull("sem \"Aguarde\"", h.controller.notice.value)
        assertEquals("um pedido por turno", 2, h.chat.requests.size)
        assertEquals("Em Paris são 14h.", h.controller.messages.value.last().text)
        assertEquals("texto digitado não fala", emptyList<String>(), h.synth.spoken)
        backToListening(h)
    }

    @Test
    fun `texto enviado durante a captura de voz substitui o comando falado`() = runTest {
        val h = Harness(this)
        h.start()
        runCurrent()
        h.mic.emit(WAKE)
        runCurrent()
        assertTrue(h.state is AssistantState.Capturing)
        h.controller.submitText("oi")
        runCurrent()
        advanceTimeBy(AssistantConfig().reopenMicDelayMs + 1)
        runCurrent()
        assertEquals(listOf("oi", "São dez horas. Algo mais?"), h.controller.messages.value.map { it.text })
        assertEquals(1, h.chat.requests.size)
        assertEquals("nada transcrito", 0, h.recognizer.inputs.size)
    }

    @Test
    fun `texto sem sessao durante outro texto substitui o anterior`() = runTest {
        val h = Harness(this)
        var first = true
        h.chat.reply = {
            if (first) {
                first = false
                flow<ChatChunk> { awaitCancellation() }
            } else {
                flow { emit(ChatChunk("Segunda.")) }
            }
        }
        h.controller.submitText("primeira")
        runCurrent()
        h.controller.submitText("segunda")
        runCurrent()
        assertEquals(2, h.chat.requests.size)
        assertEquals("Segunda.", h.controller.messages.value.last().text)
        assertEquals(AssistantState.Stopped, h.state)
    }

    @Test
    fun `modalidade - texto digitado com sessao ativa nunca fala, nao pede foco e a voz segue falando`() = runTest {
        val h = Harness(this)
        h.start()
        runCurrent()
        h.controller.submitText("oi")
        runCurrent()
        assertTrue("texto digitado não fala (ADR 0031)", h.synth.spoken.isEmpty())
        assertEquals(0, h.focus.acquires)
        assertEquals(0, h.cues.wakes)
        assertEquals(listOf("oi", "São dez horas. Algo mais?"), h.controller.messages.value.map { it.text })
        backToListening(h)
        assertTrue(h.mic.isOpen)
        // Pela voz continua falando.
        h.recognizer.result = "e agora?"
        h.speakCommand()
        runCurrent()
        assertEquals(listOf("São dez horas.", "Algo mais?"), h.synth.spoken)
        assertTrue(h.focus.held)
    }

    @Test
    fun `modalidade - erro e avisos de texto digitado com sessao nao tocam tom nem falam`() = runTest {
        val h = Harness(this)
        h.chat.retryNotice = RetryNotice(attempt = 1, delayMs = 5_000)
        h.chat.reply = { flow { throw LlmException.Http(422, "budget_exceeded") } }
        h.start()
        runCurrent()
        h.controller.submitText("oi")
        advanceTimeBy(200)
        runCurrent()
        assertTrue(h.synth.spoken.isEmpty())
        assertEquals(0, h.cues.errors)
        assertNotNull(h.controller.notice.value)
    }

    @Test
    fun `modalidade - texto digitado com sessao confirma na janela sem fala nem bipe`() = runTest {
        val remote = RecordingRemoteTools()
        val h = Harness(this, agentTools = LiteLlmAgentTools(remote))
        h.chat.events = toolCallThen("Pronto.", ToolCall("g1", "ha-homeassistant__abrir_garagem", "{}"))
        h.start()
        runCurrent()
        h.controller.submitText("abre a garagem")
        runCurrent()
        assertTrue("pergunta só na tela", h.synth.spoken.isEmpty())
        advanceTimeBy(AssistantConfig().reopenMicDelayMs + 1)
        runCurrent()
        assertEquals(AssistantState.Confirming(), h.state)
        assertTrue(h.mic.isOpen)
        assertEquals("sem bipe", 0, h.cues.wakes)
        h.recognizer.result = "sim"
        h.mic.emit(SPEECH, times = 3)
        h.mic.emit(SILENCE, times = 2)
        runCurrent()
        assertEquals(1, remote.calls.size)
        assertTrue(h.synth.spoken.isEmpty())
        assertTrue(h.controller.messages.value.last().text.endsWith("Pronto."))
        assertEquals(0, h.focus.acquires)
    }

    @Test
    fun `modalidade - pedido digitado bloqueado retoma no desbloqueio so na tela`() = runTest {
        val remote = RecordingRemoteTools()
        val h = Harness(this, agentTools = LiteLlmAgentTools(remote))
        lockedRequest(h)
        assertEquals(InputModality.TEXT, h.controller.pendingUnlock.value?.modality)
        assertTrue(h.synth.spoken.isEmpty())
        h.locked = false
        h.lockPeriod = 4
        h.chat.events = { _, _ -> flow { emit(ChatEvent.Text("Abri a garagem.")) } }
        h.controller.onDeviceUnlocked(UnlockSource.USER_PRESENT)
        runCurrent()
        assertEquals("Abri a garagem.", h.controller.messages.value.last().text)
        assertTrue("retomada de pedido digitado não fala", h.synth.spoken.isEmpty())
        assertEquals(0, h.focus.acquires)
        assertEquals(AssistantState.Stopped, h.state)
    }

    @Test
    fun `modalidade - pedido falado bloqueado guarda VOICE e o cancelamento fala tudo bem`() = runTest {
        val h = Harness(this, agentTools = LiteLlmAgentTools(RecordingRemoteTools()))
        h.locked = true
        h.lockPeriod = 3
        h.chat.events = { _, _ -> flow { emit(ChatEvent.ToolCalls(listOf(ToolCall("u1", ToolRegistry.REQUEST_UNLOCK, """{"motivo":"abrir a garagem"}""")))) } }
        h.start()
        runCurrent()
        h.speakCommand()
        runCurrent()
        assertNull("pedido de desbloqueio espera a frase acabar (sem cauda)", h.controller.pendingUnlock.value)
        assertEquals(AssistantState.Speaking, h.state)
        h.synth.finish()
        runCurrent()
        assertEquals(InputModality.VOICE, h.controller.pendingUnlock.value?.modality)
        backToListening(h)
        h.synth.autoFinish = true
        h.controller.onUnlockCancelled()
        runCurrent()
        assertNull(h.controller.pendingUnlock.value)
        assertEquals(AssistantController.REPLY_UNLOCK_CANCELLED, h.synth.spoken.last())
        assertEquals(AssistantController.REPLY_UNLOCK_CANCELLED, h.controller.messages.value.last().text)
    }

    @Test
    fun `falha do microfone durante a cauda cala a fala e vira Error`() = runTest {
        val h = Harness(this)
        voiceReplyInTail(h)
        h.mic.failureFlow.tryEmit("leitura falhou")
        runCurrent()
        assertTrue(h.state is AssistantState.Error)
        assertFalse(h.synth.isSpeaking.value)
        assertFalse(h.focus.held)
    }

    @Test
    fun `parar a sessao durante a cauda cala a fala e solta o foco`() = runTest {
        val h = Harness(this)
        voiceReplyInTail(h)
        h.controller.stop()
        runCurrent()
        assertEquals(AssistantState.Stopped, h.state)
        assertFalse(h.synth.isSpeaking.value)
        assertFalse(h.focus.held)
        assertFalse(h.mic.isOpen)
    }

    private class RecordingRemoteTools : RemoteToolClient {
        val calls = mutableListOf<Pair<String, String>>()
        override suspend fun callMcp(baseUrl: String, apiKey: String, server: String, tool: String, arguments: JsonObject): McpCallResult {
            calls += server to tool
            return McpCallResult("10:00", isError = false)
        }

        override suspend fun search(baseUrl: String, apiKey: String, query: String, maxResults: Int): List<SearchResult> {
            calls += "search" to query
            return emptyList()
        }
    }

    private companion object {
        const val CHUNK = 1_600 // 100 ms
        const val WAKE_LEVEL = 0.9f
        val WAKE = FloatArray(CHUNK) { WAKE_LEVEL }
        val SPEECH = FloatArray(CHUNK) { 0.5f }
        val SILENCE = FloatArray(CHUNK)

        /** Instrução de modo com o aparelho desbloqueado e sem ferramentas oferecidas (AgentTools.None). */
        val UNLOCKED_NO_TOOLS = VoiceSystemPrompt.AgentContext(locked = false, homeAssistant = false, webSearch = false)
    }
}
