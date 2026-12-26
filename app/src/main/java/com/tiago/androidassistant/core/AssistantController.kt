package com.tiago.androidassistant.core

import com.tiago.androidassistant.audio.stt.STT_SAMPLE_RATE
import com.tiago.androidassistant.audio.stt.SpeechRecognizer
import com.tiago.androidassistant.audio.tts.SpeechSynthesizer
import com.tiago.androidassistant.audio.tts.StreamingTts
import com.tiago.androidassistant.audio.tts.StreamingTtsState
import com.tiago.androidassistant.audio.tts.TtsEvent
import com.tiago.androidassistant.audio.vad.VadEvent
import com.tiago.androidassistant.audio.vad.VoiceActivityDetector
import com.tiago.androidassistant.audio.wake.WakeWordDetection
import com.tiago.androidassistant.audio.wake.WakeWordDetector
import com.tiago.androidassistant.data.AppSettings
import com.tiago.androidassistant.agent.AgentMode
import com.tiago.androidassistant.agent.AgentProfiles
import com.tiago.androidassistant.agent.AgentTools
import com.tiago.androidassistant.agent.AgentTurn
import com.tiago.androidassistant.agent.ToolAssessment
import com.tiago.androidassistant.agent.ToolDecision
import com.tiago.androidassistant.agent.ToolGuard
import com.tiago.androidassistant.agent.ToolInfo
import com.tiago.androidassistant.agent.ToolMessages
import com.tiago.androidassistant.agent.ToolOutcome
import com.tiago.androidassistant.agent.ToolPolicy
import com.tiago.androidassistant.agent.ToolRegistry
import com.tiago.androidassistant.agent.ToolRisk
import com.tiago.androidassistant.agent.ToolTarget
import com.tiago.androidassistant.llm.ChatClient
import com.tiago.androidassistant.llm.ChatEvent
import com.tiago.androidassistant.llm.ChatMessage
import com.tiago.androidassistant.llm.LlmConfig
import com.tiago.androidassistant.llm.LlmException
import com.tiago.androidassistant.llm.RetryNotice
import com.tiago.androidassistant.llm.ToolCall
import com.tiago.androidassistant.llm.ToolDefinition
import com.tiago.androidassistant.llm.VoiceSystemPrompt
import com.tiago.androidassistant.audio.stt.FallbackSpeechRecognizer
import com.tiago.androidassistant.observability.Attr
import com.tiago.androidassistant.observability.ConfirmAnswerCode
import com.tiago.androidassistant.observability.DownloadModeCode
import com.tiago.androidassistant.observability.ErrorCategory
import com.tiago.androidassistant.observability.FailureKind
import com.tiago.androidassistant.observability.SessionStage
import com.tiago.androidassistant.observability.HttpStatusClass
import com.tiago.androidassistant.observability.LlmErrorKind
import com.tiago.androidassistant.observability.MicStage
import com.tiago.androidassistant.observability.SessionKind
import com.tiago.androidassistant.observability.SpanOp
import com.tiago.androidassistant.observability.SpanResult
import com.tiago.androidassistant.observability.StageResult
import com.tiago.androidassistant.observability.SttEngine
import com.tiago.androidassistant.observability.Telemetry
import com.tiago.androidassistant.observability.TelemetryAttrs
import com.tiago.androidassistant.observability.TelemetryEvent
import com.tiago.androidassistant.observability.TelemetrySpan
import com.tiago.androidassistant.observability.ToolDecisionCode
import com.tiago.androidassistant.observability.ToolRiskCode
import com.tiago.androidassistant.observability.ToolTargetCode
import com.tiago.androidassistant.observability.TurnOutcome
import com.tiago.androidassistant.observability.TurnTrigger
import com.tiago.androidassistant.observability.safe
import com.tiago.androidassistant.observability.spanResultOf
import com.tiago.androidassistant.observability.stage
import com.tiago.androidassistant.observability.stageResult
import java.io.IOException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.FlowCollector
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.filterIsInstance
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.merge
import kotlinx.coroutines.flow.onCompletion
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.selects.select
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.coroutines.yield
import java.util.UUID
import java.util.concurrent.atomic.AtomicLong

/**
 * Máquina de estados do assistente de voz (ver [AssistantState]).
 *
 * Uma sessão ([start] → [stop]) carrega os motores ([VoiceEngineLoader]), abre o
 * [Microphone] uma vez e repete:
 *
 * 1. **Listening**: cada bloco de áudio vai para o KWS até a wake word.
 * 2. **Capturing**: o MESMO fluxo de áudio passa a ir para o VAD até `SpeechEnded`
 *    (ou timeout sem fala / teto de captura).
 * 3. Microfone fechado; **Transcribing** (Whisper no aparelho ou LiteLLM, ver
 *    [SttRoutingEngineLoader]); texto vazio volta a escutar.
 * 4. **Thinking**: histórico + pergunta vão ao [ChatClient] em streaming; os deltas
 *    aparecem em [messages] e alimentam o [StreamingTts] frase a frase (**Speaking**).
 * 5. Texto da resposta completo (ADR 0031) → o turno termina e, se o TTS ainda fala, a sessão
 *    passa a [AssistantState.SpeakingListening]: depois de [AssistantConfig.reopenMicDelayMs]
 *    o microfone reabre para o KWS e o texto digitado volta a ser aceito, com a fala terminando
 *    em segundo plano ("cauda"). Sem fala restante, direto para [AssistantState.Listening].
 *
 * Wake lock parcial e foco de áudio da wake word até a fala acabar; sem foco
 * (ligação em curso) a resposta fica só na tela. Falhas no caminho de voz tocam um tom
 * de erro ([AudioCues.onError]) além do aviso; LLM/TTS têm teto [AssistantConfig.replyTimeoutMs].
 *
 * Modalidade (ADR 0031): só pedido por voz ([InputModality.VOICE]: wake word, invocação, retomada
 * de pedido falado) fala a resposta; texto digitado responde só na tela, sem foco de áudio, TTS
 * nem tom, mesmo com a escuta contínua.
 *
 * Decisões: microfone fechado enquanto transcreve/pensa e enquanto o texto da resposta ainda chega
 * (evita eco no KWS/VAD; interrupção por [cancelTurn]). Na cauda da fala o KWS escuta, com duas
 * defesas contra eco: se a resposta cita a wake word ([AssistantConfig.wakeEchoTerms]) o
 * microfone fica fechado até a fala acabar (só texto e Parar valem); e a wake word ouvida na
 * cauda primeiro cala o TTS, espera a cauda do alto-falante e descarta o áudio antes de capturar
 * o comando. Um novo pedido (wake word, texto, invocação, retomada) sempre cala a fala anterior
 * antes de começar; a fila de pedidos é de um só e os turnos são sequenciais (sem turno nem
 * ferramenta duplicados). Foco de áudio transitório com ducking até a fala acabar; histórico só em
 * memória ([AssistantConfig.maxHistoryExchanges] trocas).
 *
 * Privacidade na tela bloqueada: [deviceLock] é consultado a cada interação. Com o aparelho
 * bloqueado (ou a tela apagada), o pedido ao LLM leva só as trocas feitas **desde o
 * bloqueio, na mesma invocação/painel** ([lockedHistory]), nunca a conversa de antes — quem
 * está diante do aparelho bloqueado não consegue perguntar (nem ouvir) o que foi conversado
 * antes. Esse contexto bloqueado é descartado quando muda o período de bloqueio
 * ([DeviceLock.lockPeriod]: desbloqueio real ou tela apagada, mesmo sem interação), numa
 * interação desbloqueada, numa nova invocação do sistema, ao fechar o painel ([endInvocation]),
 * ao parar e em [clearConversation]. As trocas feitas bloqueado entram também no histórico normal (aparecem
 * no app depois do desbloqueio, como já apareciam na tela), então a continuidade desbloqueada
 * segue como antes.
 *
 * Erros de uma interação (sem settings, rede/HTTP, TTS, texto vazio) vão para
 * [notice] e a sessão continua; erros da sessão (modelos, microfone) param em
 * [AssistantState.Error].
 *
 * Todos os métodos públicos podem ser chamados de qualquer thread. [scope] precisa
 * de um dispatcher de uma thread por vez (ex.: `Dispatchers.Default.limitedParallelism(1)`):
 * o estado interno só é tocado nele, e o KWS/VAD rodam nele (fora da main thread).
 */
class AssistantController(
    private val scope: CoroutineScope,
    private val engineLoader: VoiceEngineLoader,
    private val microphone: Microphone,
    private val chatClient: ChatClient,
    private val synthesizer: SpeechSynthesizer,
    private val settings: suspend () -> AppSettings,
    private val audioFocus: AudioFocus = AudioFocus.None,
    private val cues: AudioCues = AudioCues.None,
    private val wakeLock: CpuWakeLock = CpuWakeLock.None,
    private val config: AssistantConfig = AssistantConfig(),
    private val log: (String, Throwable?) -> Unit = { _, _ -> },
    /** Inclui corpo/detalhe bruto no log de falhas do LLM (somente build debug). */
    private val logLlmDiagnostics: Boolean = false,
    private val diagnostics: AudioDiagnostics = AudioDiagnostics.None,
    /** Painel para interações da wake word (app em segundo plano/tela bloqueada). */
    private val surface: AssistantSurface = AssistantSurface.None,
    /**
     * Aparelho bloqueado: a interação não leva a conversa anterior ao LLM. Sem default de
     * propósito (na dúvida, bloqueado): produção passa `KeyguardDeviceLock`; testes, um fake
     * ou [DeviceLock.Unlocked].
     */
    private val deviceLock: DeviceLock,
    /** Ferramentas do agente (ADR 0024); [AgentTools.None] = turno só texto. */
    private val agentTools: AgentTools = AgentTools.None,
    /** Relógio monotônico (ms) do prazo do pedido pendente; testes passam o tempo virtual. */
    private val clock: () -> Long = { System.nanoTime() / 1_000_000 },
    /**
     * Telemetria do pipeline (ADR 0029): só códigos fixos, números e booleanos; embrulhada em
     * [safe], nunca quebra o fluxo. [Telemetry.None] sem DSN e nos testes que não a observam.
     */
    telemetry: Telemetry = Telemetry.None,
) {
    private val telemetry: Telemetry = telemetry.safe()
    private val _state = MutableStateFlow<AssistantState>(AssistantState.Stopped)
    val state: StateFlow<AssistantState> = _state.asStateFlow()

    private val _messages = MutableStateFlow<List<ConversationMessage>>(emptyList())

    /** Conversa da tela (inclui a resposta em streaming). */
    val messages: StateFlow<List<ConversationMessage>> = _messages.asStateFlow()

    private val _notice = MutableStateFlow<String?>(null)

    /** Último aviso de uma interação que falhou (não para a sessão); `null` = nada. */
    val notice: StateFlow<String?> = _notice.asStateFlow()

    private val _voiceDraft = MutableStateFlow<String?>(null)

    /**
     * Fala já transcrita de um comando por voz (wake word ou microfone), em espera de virar a
     * mensagem do turno (issue #98): a tela a escreve no campo do composer e o envio é automático,
     * logo em seguida. `null` fora dessa janela. O STT é em lote: o texto chega inteiro, sem parciais.
     */
    val voiceDraft: StateFlow<String?> = _voiceDraft.asStateFlow()

    private val history = ConversationHistory(config.maxHistoryExchanges)

    private val _pendingUnlock = MutableStateFlow<PendingUnlock?>(null)

    /**
     * Pedido feito com o celular bloqueado esperando o desbloqueio (ADR 0026); `null` = nenhum. O
     * painel pede o desbloqueio do sistema enquanto houver um; [onDeviceUnlocked],
     * [onUnlockCancelled] e [onScreenOff] resolvem.
     */
    val pendingUnlock: StateFlow<PendingUnlock?> = _pendingUnlock.asStateFlow()
    private var pendingExpiry: Job? = null
    private var nextPendingId = 1L

    /** Cartão de ações do pedido pendente ([pendingUnlock]); recebe o desfecho ao resolver. */
    private var pendingCardId: Long? = null

    /** Retomada esperando a sessão ficar livre (só no dispatcher de [scope]). */
    private var resumeQueued: PendingUnlock? = null

    /** Contexto das interações com o aparelho bloqueado, só desde o bloqueio/invocação atual. */
    private val lockedHistory = ConversationHistory(config.maxHistoryExchanges)

    /**
     * Muda a cada descarte do contexto bloqueado: uma resposta que termina depois do descarte
     * (ex.: painel fechado com a escuta contínua seguindo) não volta para o novo contexto.
     */
    private var lockedEpoch = 0L

    /** [DeviceLock.lockPeriod] a que [lockedHistory] pertence; `null` = nenhum. */
    private var lockedPeriod: Long? = null

    /** `litellm_session_id` da conversa normal; muda ao limpar a conversa. */
    private var conversationSessionId = newSessionId()

    /** `litellm_session_id` do contexto bloqueado; muda a cada descarte desse contexto. */
    private var lockedSessionId = newSessionId()

    private fun resetLockedContext() {
        lockedHistory.clear()
        lockedEpoch++
        lockedPeriod = null
        lockedSessionId = newSessionId()
    }

    // A fala corre num escopo próprio: a falha do stream do LLM vira estado do
    // StreamingTts (e é tratada aqui), não exceção solta no escopo do app.
    private val ttsScope = CoroutineScope(
        scope.coroutineContext + SupervisorJob(scope.coroutineContext[Job]) +
            CoroutineExceptionHandler { _, e ->
                log("Fala interrompida por erro", e)
                reportFailure(ErrorCategory.TTS, TelemetryEvent.TTS_FAILED, e)
            },
    )
    private val streamingTts = StreamingTts(synthesizer, ttsScope)

    /** Pedidos que interrompem a espera da wake word: texto digitado ou invocação do sistema. */
    private sealed interface Request {
        class Text(val text: String) : Request
        data object Invoke : Request

        /** Pedido pendente desbloqueado ([resumeQueued]). */
        data object Resume : Request
    }

    private val requests = Channel<Request>(Channel.CONFLATED)

    // start()/stop() suspendem (cancelAndJoin): sem isto um stop() podia rodar no meio de
    // um start() e deixar uma sessão órfã com o microfone aberto.
    private val lifecycle = Mutex()

    // Só tocados no dispatcher de [scope].
    private var session: Job? = null
    private var turn: Job? = null
    private var micOpen = false

    /** Fala restante de uma resposta com texto já completo (ADR 0031); `null` = nenhuma. */
    /** Primeiro erro do TTS de uma fala (coletado fora do turno, para valer também na cauda). */
    private class TtsErrorWatch {
        var message: String? = null
    }

    private class SpeechTail(val job: Job, val echoRisk: Boolean) {
        /** Calada por Parar, novo pedido ou fim da sessão (não é erro de TTS). */
        var stopped = false

        /** O turno de voz (issue #79) só fecha quando a cauda acaba ou é calada, uma vez. */
        var voiceTurnEnded = false
    }

    /** Só tocado no dispatcher de [scope]. */
    private var tail: SpeechTail? = null

    /** A fala foi calada por um pedido ainda na fila: a captura seguinte descarta o eco (só no dispatcher). */
    private var echoToSettle = false

    /** KWS residente da sessão contínua (só no dispatcher de [scope]). */
    private var wake: WakeWordDetector? = null
    private var nextMessageId = 1L

    /** Sessão aberta por [invoke]: termina sozinha depois de UMA interação. */
    private var oneShot = false

    /** Há um [Request.Invoke] na fila (a sessão one-shot não pode terminar antes dele). */
    private var invokePending = false

    // Amostras efetivamente enfileiradas no canal de áudio (incrementadas ao enfileirar e
    // descontadas ao consumir ou ao descartar pelo DROP_OLDEST): mede o backlog real, que
    // conta nos prazos de captura (o prazo começa no bipe) e no diagnóstico de atraso.
    private val queuedSamples = AtomicLong()

    /**
     * Inicia a sessão de escuta contínua (ou tenta de novo depois de um [AssistantState.Error]).
     * Com uma sessão já aberta por [invoke], ela passa a ser contínua. [onSessionEnd] é
     * chamado quando a sessão criada aqui termina, por [stop] ou por falha (o serviço usa
     * para se encerrar).
     */
    fun start(
        onSessionEnd: () -> Unit = {},
        downloadMode: ModelDownloadMode = ModelDownloadMode.ALLOW_METERED,
    ) = launchSession(continuous = true, invoke = false, onSessionEnd, downloadMode)

    /**
     * Invocação explícita (botão/gesto de assistente do sistema): captura o comando já,
     * sem esperar "oi, Lume". Sem sessão, abre uma sessão de UMA interação, que termina
     * sozinha (microfone e motores soltos). Com a escuta contínua ligada, só antecipa a
     * próxima interação e volta a escutar depois; uma interação em curso é cancelada.
     */
    fun invoke(
        onSessionEnd: () -> Unit = {},
        downloadMode: ModelDownloadMode = ModelDownloadMode.ALLOW_METERED,
    ) = launchSession(continuous = false, invoke = true, onSessionEnd, downloadMode)

    /**
     * `true` se há uma sessão em curso. Quem recebe o `onSessionEnd` de uma sessão usa para não
     * encerrar por engano uma sessão nova, iniciada logo depois da falha da anterior.
     */
    suspend fun hasActiveSession(): Boolean = lifecycle.withLock { session?.isActive == true }

    /** `true` se ainda falta baixar algum modelo (~104 MB quando faltam STT/VAD). */
    fun requiresModelDownload(): Boolean = engineLoader.requiresDownload()

    /**
     * A superfície da invocação foi fechada: encerra a sessão se ela é só da invocação.
     * A escuta contínua (ligada pelo usuário) continua.
     */
    fun endInvocation() {
        scope.launch {
            resetLockedContext() // o painel fechou: um próximo painel bloqueado começa do zero
            lifecycle.withLock { if (oneShot) stopLocked() }
        }
    }

    private fun launchSession(
        continuous: Boolean,
        invoke: Boolean,
        onSessionEnd: () -> Unit,
        downloadMode: ModelDownloadMode,
    ) {
        scope.launch {
            // Nova invocação do sistema = novo painel: não herda o contexto bloqueado anterior.
            if (invoke) resetLockedContext()
            lifecycle.withLock {
                if (session?.isActive == true) {
                    if (continuous) oneShot = false
                    if (invoke) {
                        turn?.cancel()
                        // Cala já a fala de uma resposta completa; a captura descarta o eco dela.
                        if (stopTail()) echoToSettle = true
                        queueInvoke()
                    }
                    return@withLock
                }
                turn?.cancelAndJoin() // interação por texto avulsa
                _notice.value = null
                while (requests.tryReceive().isSuccess) Unit // pedidos de sessões anteriores
                invokePending = false
                oneShot = !continuous
                if (invoke) queueInvoke()
                // UNDISPATCHED: o try/finally já vale mesmo se um stop() cancelar antes do
                // 1º dispatch — onSessionEnd é sempre chamado.
                session = scope.launch(start = CoroutineStart.UNDISPATCHED) {
                    try {
                        runSession(downloadMode)
                    } finally {
                        // Sai de `session` antes de avisar: um start() logo depois (Tentar de
                        // novo) cria sessão nova em vez de ser engolido, e hasActiveSession()
                        // não confunde esta sessão terminando com uma nova.
                        if (session === coroutineContext[Job]) session = null
                        onSessionEnd()
                    }
                }
            }
        }
    }

    private fun queueInvoke() {
        invokePending = true
        requests.trySend(Request.Invoke)
    }

    /** Encerra a sessão e solta o microfone. Mantém um [AssistantState.Error] visível. */
    fun stop() {
        scope.launch {
            lifecycle.withLock { stopLocked() }
        }
    }

    private suspend fun stopLocked() {
        session?.cancelAndJoin()
        session = null
        turn?.cancelAndJoin()
        stopTail()
        oneShot = false
        resetLockedContext()
        if (_state.value !is AssistantState.Error) _state.value = AssistantState.Stopped
    }

    /**
     * **Parar** (ADR 0031): interrompe a interação em curso (captura, transcrição, LLM ou fala) e
     * volta a escutar. Com o texto da resposta já completo e o TTS ainda falando, só cala a fala:
     * a resposta fica inteira (DONE) na tela e no contexto.
     */
    fun cancelTurn() {
        scope.launch {
            val current = turn
            if (current?.isActive == true) {
                current.cancel()
            } else if (stopTail() && _state.value == AssistantState.SpeakingListening && micOpen) {
                _state.value = AssistantState.Listening
            }
        }
    }

    /**
     * Cala a fala restante de uma resposta já completa e solta o foco dela; `true` se havia uma.
     * Chamado antes de qualquer novo pedido: a fala anterior nunca se sobrepõe à nova interação.
     */
    private fun stopTail(): Boolean {
        val current = tail ?: return false
        tail = null
        current.stopped = true
        if (!current.job.isCompleted) streamingTts.stop()
        endVoiceTurn(current)
        audioFocus.release()
        return true
    }

    private fun endVoiceTurn(t: SpeechTail) {
        if (t.voiceTurnEnded) return
        t.voiceTurnEnded = true
        synthesizer.endTurn()
    }

    /** A cauda [ended] acabou sozinha: solta o foco e volta a [AssistantState.Listening]. Idempotente. */
    private fun endTail(ended: SpeechTail) {
        if (tail !== ended) return
        tail = null
        audioFocus.release()
        // Listening só com o KWS de fato ouvindo; com o microfone ainda fechado, o laço da sessão
        // passa a Listening quando reabrir.
        if (_state.value == AssistantState.SpeakingListening && micOpen) _state.value = AssistantState.Listening
    }

    /**
     * O texto da resposta está completo e o TTS ainda fala: a fala vira a cauda do turno, que
     * termina já. [echoRisk]: a resposta cita a wake word (o KWS fica fechado até a fala acabar).
     */
    private fun beginTail(speech: Job, echoRisk: Boolean, errors: Job, watch: TtsErrorWatch) {
        val started = SpeechTail(speech, echoRisk)
        tail = started
        _state.value = AssistantState.SpeakingListening
        scope.launch {
            speech.join()
            yield() // erros já emitidos pelo sintetizador chegam ao coletor antes de fechá-lo
            errors.cancel()
            var error = watch.message
            val stopped = started.stopped
            if (!stopped && error == null) {
                (streamingTts.state.value as? StreamingTtsState.Error)?.let { error = it.message }
            }
            endVoiceTurn(started)
            endTail(started)
            if (!stopped) error?.let { warn("Sem voz: $it", tone = true) }
        }
    }

    /**
     * Envia um comando por texto (sempre [InputModality.TEXT]: resposta só na tela, ADR 0031). Vale
     * em qualquer estado (issue #94): com um turno em curso ([acceptsText] falso: ouvindo o comando,
     * transcrevendo, pensando, falando, confirmando) ele é interrompido e substituído, como os outros
     * pedidos novos; a fala de uma resposta completa é calada. Um turno por vez (o anterior termina
     * antes de o novo começar), sem duplicar turno nem ferramenta. Sem sessão responde direto.
     */
    fun submitText(text: String) {
        val trimmed = text.trim()
        if (trimmed.isEmpty()) return
        scope.launch {
            if (session?.isActive == true) {
                if (!_state.value.acceptsText) turn?.cancel() // a mensagem substitui o turno em curso
                stopTail() // e cala já a fala da resposta anterior
                requests.trySend(Request.Text(trimmed))
                return@launch
            }
            turn?.cancelAndJoin() // texto avulso em curso: o novo substitui
            turn = launch {
                val trace = TurnTrace(TurnTrigger.TEXT)
                var cause: Throwable? = null
                try {
                    _notice.value = null
                    trace.span.set(Attr.SPEAK, false)
                    converse(trimmed, speak = false, modality = InputModality.TEXT, trace = trace)
                } catch (e: CancellationException) {
                    cause = e
                    throw e
                } catch (e: Exception) {
                    log("Falha na interação por texto", e)
                    trace.fail(ErrorCategory.TEXT_TURN, e)
                    _notice.value = e.message ?: e.javaClass.simpleName
                } finally {
                    trace.end(cause)
                    if (session?.isActive != true) _state.value = AssistantState.Stopped
                }
            }
        }
    }

    fun dismissNotice() {
        _notice.value = null
    }

    // ---------------------------------------------------------------- desbloqueio (Fase 3)

    /**
     * O usuário desbloqueou (callback do `requestDismissKeyguard` do painel ou
     * `ACTION_USER_PRESENT`). Com um pedido pendente válido (mesmo período de bloqueio, dentro do
     * prazo), consome o pedido e abre um turno **desbloqueado** com o texto original; o modelo
     * replaneja do zero e a ação sensível desse pedido dispensa a confirmação. O segundo aviso do
     * mesmo desbloqueio não acha mais o pedido.
     */
    fun onDeviceUnlocked(source: UnlockSource) {
        scope.launch {
            val pending = _pendingUnlock.value ?: return@launch
            val period = runCatching { deviceLock.lockPeriod() }.getOrNull()
            if (!pending.matches(clock(), period)) {
                log("Desbloqueio ($source) não vale para o pedido pendente", null)
                val expired = pending.isExpired(clock())
                clearPending(if (expired) ToolActivityState.TIMED_OUT else ToolActivityState.INTERRUPTED)
                telemetry.event(if (expired) TelemetryEvent.UNLOCK_EXPIRED else TelemetryEvent.UNLOCK_DISCARDED)
                _notice.value = if (expired) NOTICE_UNLOCK_EXPIRED else NOTICE_UNLOCK_DISCARDED
                return@launch
            }
            clearPending(ToolActivityState.UNLOCKED)
            log("Desbloqueio ($source): retomando o pedido pendente", null)
            // O keyguard pode ainda estar saindo: o modo do turno vem do aparelho, não do aviso.
            val unlocked = withTimeoutOrNull(config.unlockSettleMs) {
                while (runCatching { deviceLock.isLocked() }.getOrDefault(true)) delay(UNLOCK_POLL_MS)
                true
            } != null
            if (!unlocked) {
                telemetry.event(TelemetryEvent.UNLOCK_NOT_CONFIRMED)
                _notice.value = NOTICE_UNLOCK_NOT_CONFIRMED
                return@launch
            }
            telemetry.event(
                TelemetryEvent.UNLOCK_RESUMED,
                TelemetryAttrs.of {
                    put(Attr.PENDING_AGE_MS, (clock() - pending.createdAtMs).coerceAtLeast(0))
                    put(Attr.SESSION_KIND, if (session?.isActive == true) SessionKind.CONTINUOUS else SessionKind.ONE_SHOT)
                },
            )
            if (session?.isActive == true) {
                resumeQueued = pending
                requests.trySend(Request.Resume)
            } else {
                turn?.cancelAndJoin()
                turn = launch { runResume(pending) }
            }
        }
    }

    /**
     * Desbloqueio cancelado ou com erro no painel: "Tudo bem, não vou fazer" na tela (e falado só
     * se o pedido foi por voz) e descarta.
     */
    fun onUnlockCancelled() {
        scope.launch {
            val pending = _pendingUnlock.value ?: return@launch
            clearPending(ToolActivityState.DECLINED)
            telemetry.event(TelemetryEvent.UNLOCK_CANCELLED)
            addMessage(MessageRole.ASSISTANT, REPLY_UNLOCK_CANCELLED)
            if (pending.modality != InputModality.VOICE) return@launch // pedido digitado: só na tela
            if (turn?.isActive == true) return@launch // não fala por cima de outro turno
            stopTail()
            if (audioFocus.acquire(onLost = {})) {
                try {
                    speakNotice(REPLY_UNLOCK_CANCELLED)
                } finally {
                    audioFocus.release()
                }
            }
        }
    }

    /** Tela apagada: o período de bloqueio do pedido acabou; descarta em silêncio (aviso na tela). */
    fun onScreenOff() {
        scope.launch {
            if (_pendingUnlock.value == null) return@launch
            clearPending()
            telemetry.event(TelemetryEvent.UNLOCK_DISCARDED)
            _notice.value = NOTICE_UNLOCK_DISCARDED
        }
    }

    private fun createPending(text: String, reason: String, period: Long?, cardId: Long?, modality: InputModality) {
        clearPending()
        if (period == null) {
            log("Sem período de bloqueio: pedido pendente não criado", null)
            cardId?.let { closeOpenActions(it, ToolActivityState.INTERRUPTED) }
            return
        }
        val now = clock()
        val pending = PendingUnlock(nextPendingId++, text, reason, period, now, now + config.pendingUnlockTtlMs, modality)
        _pendingUnlock.value = pending
        pendingCardId = cardId
        pendingExpiry = scope.launch {
            delay(config.pendingUnlockTtlMs)
            if (_pendingUnlock.value?.id == pending.id) {
                log("Pedido pendente expirou sem desbloqueio", null)
                telemetry.event(TelemetryEvent.UNLOCK_EXPIRED)
                _pendingUnlock.value = null
                pendingCardId?.let { closeOpenActions(it, ToolActivityState.TIMED_OUT) }
                pendingCardId = null
                _notice.value = NOTICE_UNLOCK_EXPIRED
            }
        }
    }

    /** Descarta o pedido pendente; o cartão dele fecha com [cardState] (padrão: interrompido). */
    private fun clearPending(cardState: ToolActivityState = ToolActivityState.INTERRUPTED) {
        pendingExpiry?.cancel()
        pendingExpiry = null
        _pendingUnlock.value = null
        resumeQueued = null
        pendingCardId?.let { closeOpenActions(it, cardState) }
        pendingCardId = null
    }

    /**
     * Retomada sem sessão de escuta (a invocação já terminou), sem microfone: com voz se o pedido
     * original foi falado; pedido digitado retoma só na tela, sem foco de áudio.
     */
    private suspend fun runResume(pending: PendingUnlock) {
        var focused = false
        val voice = pending.modality == InputModality.VOICE
        val trace = TurnTrace(TurnTrigger.UNLOCK_RESUME)
        var cause: Throwable? = null
        try {
            _notice.value = null
            wakeLock.acquire()
            if (voice) focused = audioFocus.acquire(onLost = ::cancelTurn)
            trace.focus(focused)
            runCatching { surface.showForWake() }.onFailure { onSurfaceFailure("Painel da retomada falhou", it) }
            converse(pending.text, speak = focused, modality = pending.modality, audio = null, resume = pending, trace = trace)
            if (voice && !focused && _notice.value == null) _notice.value = NOTICE_FOCUS_DENIED
        } catch (e: CancellationException) {
            cause = e
            throw e
        } catch (e: Exception) {
            log("Retomada do pedido pendente falhou", e)
            trace.fail(ErrorCategory.RESUME, e)
            warn(e.message ?: e.javaClass.simpleName, tone = focused)
        } finally {
            trace.end(cause)
            audioFocus.release()
            wakeLock.release()
            if (session?.isActive != true) _state.value = AssistantState.Stopped
        }
    }

    /** Limpa a conversa da tela e o contexto enviado ao LLM. */
    fun clearConversation() {
        scope.launch {
            clearPending()
            history.clear()
            resetLockedContext()
            conversationSessionId = newSessionId()
            _messages.value = emptyList()
        }
    }

    // ---------------------------------------------------------------- sessão

    private suspend fun runSession(downloadMode: ModelDownloadMode) {
        queuedSamples.set(0)
        val audio = Channel<FloatArray>(
            capacity = AUDIO_BUFFER_CHUNKS,
            onBufferOverflow = BufferOverflow.DROP_OLDEST,
            onUndeliveredElement = { dropped -> queuedSamples.addAndGet(-dropped.size.toLong()) },
        )
        val downloadCode = when (downloadMode) {
            ModelDownloadMode.ALLOW_METERED -> DownloadModeCode.ALLOW_METERED
            ModelDownloadMode.UNMETERED_ONLY -> DownloadModeCode.UNMETERED_ONLY
        }
        var preparing = true
        var micStage = MicStage.OPEN
        try {
            telemetry.event(
                TelemetryEvent.SESSION_STARTED,
                TelemetryAttrs.of {
                    put(Attr.SESSION_KIND, if (oneShot) SessionKind.ONE_SHOT else SessionKind.CONTINUOUS)
                    put(Attr.DOWNLOAD_MODE, downloadCode)
                },
            )
            _state.value = AssistantState.Preparing(null)
            // Sessão inteira, inclusive Listening: a escuta contínua precisa seguir com a tela
            // apagada. Renovado em [AssistantConfig.wakeLockRefreshMs] (o lock tem teto).
            wakeLock.acquire()
            // Invocação: o microfone abre já, e o que for dito durante o preparo fica no
            // buffer para o VAD. Se precisar baixar modelos, fecha.
            if (invokePending) openMic(audio)
            val prepare = telemetry.startTransaction(SpanOp.VOICE_PREPARE)
            prepare.set(Attr.DOWNLOAD_MODE, downloadCode)
            var downloaded = false
            try {
                engineLoader.ensureModels(
                    onProgress = { progress ->
                        _state.value = AssistantState.Preparing(progress)
                        if (progress != null) {
                            downloaded = true
                            closeMic(audio)
                        }
                    },
                    downloadMode = downloadMode,
                )
            } catch (e: Throwable) {
                val result = spanResultOf(e)
                prepare.set(Attr.MODELS_DOWNLOADED, downloaded)
                prepare.set(Attr.RESULT, result.stageResult)
                prepare.finish(result)
                if (result == SpanResult.ERROR) {
                    telemetry.event(
                        TelemetryEvent.MODELS_FAILED,
                        TelemetryAttrs.of {
                            put(Attr.DOWNLOAD_MODE, downloadCode)
                            put(Attr.MODELS_DOWNLOADED, downloaded)
                        },
                    )
                }
                throw e
            }
            prepare.set(Attr.MODELS_DOWNLOADED, downloaded)
            prepare.set(Attr.RESULT, StageResult.OK)
            prepare.finish(SpanResult.OK)
            telemetry.event(TelemetryEvent.MODELS_READY, TelemetryAttrs.of { put(Attr.MODELS_DOWNLOADED, downloaded) })
            preparing = false
            coroutineScope {
                val failures = launch {
                    val message = microphone.failures.first()
                    micStage = MicStage.READ
                    throw MicrophoneException("Microfone: $message")
                }
                val keepAwake = launch {
                    while (true) {
                        delay(config.wakeLockRefreshMs)
                        wakeLock.acquire()
                    }
                }
                listenLoop(audio)
                failures.cancel() // sessão one-shot terminou
                keepAwake.cancel()
            }
            _state.value = AssistantState.Stopped
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            log("Sessão do assistente falhou", e)
            if (e is MicrophoneException) {
                telemetry.event(TelemetryEvent.MIC_FAILED, TelemetryAttrs.of { put(Attr.STAGE, micStage) })
            } else if (!isExpectedFailure(e)) {
                telemetry.error(ErrorCategory.SESSION, e)
            }
            telemetry.event(
                TelemetryEvent.SESSION_FAILED,
                TelemetryAttrs.of {
                    put(Attr.STAGE, if (preparing) SessionStage.PREPARE else SessionStage.LISTEN)
                    put(Attr.FAILURE_KIND, failureKind(e))
                },
            )
            _state.value = AssistantState.Error(e.message ?: e.javaClass.simpleName)
            cues.onError()
        } finally {
            closeMic(audio)
            stopTail() // sessão que falhou não deixa a fala da última resposta tocando
            audioFocus.release()
            wakeLock.release()
            wake?.close()
            wake = null
        }
    }

    private suspend fun CoroutineScope.listenLoop(audio: Channel<FloatArray>) {
        while (true) {
            val queued = resumeQueued
            val trigger = if (invokePending) {
                // Invocação: direto para a captura, sem precisar do KWS.
                requests.tryReceive()
                invokePending = false
                openMic(audio)
                Trigger.Invoke
            } else if (queued != null) {
                // Pedido pendente desbloqueado enquanto a sessão estava ocupada.
                requests.tryReceive()
                resumeQueued = null
                Trigger.Resume(queued)
            } else {
                // KWS sob demanda (uma sessão one-shot não o carrega) e residente depois.
                val detector = wake ?: run {
                    _state.value = AssistantState.Preparing(null)
                    engineLoader.loadWake().also { wake = it }
                }
                val speaking = tail
                if (speaking != null && speaking.echoRisk) {
                    // A resposta cita a wake word: o KWS não ouve a própria fala. Microfone fechado
                    // até a fala acabar; texto, invocação e Parar continuam valendo.
                    _state.value = AssistantState.SpeakingListening
                    val request = select<Trigger?> {
                        requests.onReceive { requestTrigger(it) }
                        speaking.job.onJoin { null }
                    }
                    if (request == null) {
                        if (speaking.job.isCompleted) {
                            endTail(speaking)
                            delay(config.reopenMicDelayMs) // cauda do alto-falante antes de reabrir
                        }
                        continue
                    }
                    request
                } else {
                    openMic(audio)
                    _state.value = if (speaking != null) AssistantState.SpeakingListening else AssistantState.Listening
                    awaitTrigger(detector, audio)
                }
            }
            val job = launch { runInteraction(trigger, audio) }
            turn = job
            job.join()
            turn = null
            closeMic(audio)
            // A fala que continua depois do texto completo (cauda) segura o foco até acabar.
            if (tail == null) audioFocus.release()
            if (oneShot && !invokePending && resumeQueued == null) return // invocação atendida: solta tudo
            delay(config.reopenMicDelayMs)
        }
    }

    private sealed interface Trigger {
        /** Só pedido por voz fala a resposta (ADR 0031). */
        val modality: InputModality get() = InputModality.VOICE

        class Wake(val detection: WakeWordDetection) : Trigger
        class Text(val text: String) : Trigger {
            override val modality: InputModality get() = InputModality.TEXT
        }
        data object Invoke : Trigger
        class Resume(val pending: PendingUnlock) : Trigger {
            override val modality: InputModality get() = pending.modality
        }
    }

    private fun requestTrigger(request: Request): Trigger? = when (request) {
        is Request.Text -> Trigger.Text(request.text)
        Request.Invoke -> {
            invokePending = false
            Trigger.Invoke
        }
        Request.Resume -> resumeQueued?.let {
            resumeQueued = null
            Trigger.Resume(it)
        }
    }

    /** KWS sobre o fluxo do microfone até a wake word (ou um comando por texto). */
    private suspend fun awaitTrigger(wake: WakeWordDetector, audio: Channel<FloatArray>): Trigger {
        wake.reset()
        while (true) {
            val speaking = tail
            val trigger = select<Trigger?> {
                requests.onReceive { requestTrigger(it) }
                // Fim da cauda da fala: só atualiza o estado (o KWS segue no mesmo microfone).
                if (speaking != null) {
                    speaking.job.onJoin {
                        endTail(speaking)
                        null
                    }
                }
                audio.onReceive { samples ->
                    val lag = queuedSamples.addAndGet(-samples.size.toLong()).coerceAtLeast(0)
                    diagnostics.onListeningAudio(samples, lag)
                    wake.accept(samples).firstOrNull()?.let {
                        diagnostics.onWake(it.keyword)
                        Trigger.Wake(it)
                    }
                }
            }
            if (trigger != null) return trigger
        }
    }

    private suspend fun runInteraction(trigger: Trigger, audio: Channel<FloatArray>) {
        // Sem foco (ex.: ligação em curso) não toca bipe, tom nem fala: responde só na tela.
        var focused = false
        val voice = trigger.modality == InputModality.VOICE
        val trace = TurnTrace(
            when (trigger) {
                is Trigger.Wake -> TurnTrigger.WAKE_WORD
                Trigger.Invoke -> TurnTrigger.INVOKE
                is Trigger.Text -> TurnTrigger.TEXT
                is Trigger.Resume -> TurnTrigger.UNLOCK_RESUME
            },
        )
        var cause: Throwable? = null
        try {
            _notice.value = null
            // Novo pedido durante a fala de uma resposta completa: cala essa fala antes de tudo.
            val interruptedSpeech = stopTail() || echoToSettle
            echoToSettle = false
            // Texto digitado não fala nem bipa: nem pede o foco de áudio (ADR 0031).
            if (voice) {
                focused = audioFocus.acquire(onLost = ::cancelTurn)
                if (!focused) log("Foco de áudio recusado", null)
            }
            trace.focus(focused)
            if (trigger is Trigger.Resume) {
                closeMic(audio)
                runCatching { surface.showForWake() }.onFailure { onSurfaceFailure("Painel da retomada falhou", it) }
                converse(trigger.pending.text, speak = focused, modality = trigger.modality, audio = audio, resume = trigger.pending, trace = trace)
                if (voice && !focused && _notice.value == null) _notice.value = NOTICE_FOCUS_DENIED
                return
            }
            val text = when (trigger) {
                is Trigger.Resume -> return
                is Trigger.Text -> {
                    closeMic(audio)
                    trigger.text
                }
                is Trigger.Wake, Trigger.Invoke -> {
                    if (trigger is Trigger.Wake) {
                        log("Wake word: ${trigger.detection.keyword}", null)
                        runCatching { surface.showForWake() }.onFailure { onSurfaceFailure("Painel da wake word falhou", it) }
                    } else {
                        log("Invocação do sistema", null)
                    }
                    listenForCommand(
                        fromBacklog = trigger == Trigger.Invoke,
                        focused = focused,
                        audio = audio,
                        trace = trace,
                        // Pedido com o TTS falando: o áudio no canal tem eco da fala.
                        settleEcho = interruptedSpeech,
                    )?.also { showVoiceDraft(it) } ?: return
                }
            }
            converse(text, speak = focused, modality = trigger.modality, audio = audio, trace = trace)
            if (voice && !focused && _notice.value == null) _notice.value = NOTICE_FOCUS_DENIED
        } catch (e: CancellationException) {
            cause = e
            throw e
        } catch (e: Exception) {
            log("Interação falhou", e)
            trace.fail(ErrorCategory.INTERACTION, e)
            warn(e.message ?: e.javaClass.simpleName, tone = focused)
        } finally {
            _voiceDraft.value = null
            trace.end(cause)
        }
    }

    /**
     * Captura (VAD) e transcreve um comando; `null` se não houve fala ou texto (já avisado).
     *
     * VAD e Whisper só existem durante esta etapa: o Whisper (~2 s para carregar) começa a
     * carregar junto com a captura e é fechado logo depois da transcrição, antes do LLM.
     */
    private suspend fun listenForCommand(
        fromBacklog: Boolean,
        focused: Boolean,
        audio: Channel<FloatArray>,
        trace: TurnTrace,
        settleEcho: Boolean = false,
    ): String? =
        coroutineScope {
            var recognizer: SpeechRecognizer? = null
            val loading = async { runCatching { engineLoader.loadRecognizer().also { recognizer = it } } }
            var vad: VoiceActivityDetector? = null
            try {
                val utterance = trace.span.stage(SpanOp.CAPTURE) { capture ->
                    vad = engineLoader.loadVad()
                    if (settleEcho) {
                        // A fala acabou de ser calada: espera a cauda do alto-falante e descarta o que
                        // o microfone ouviu dela, para o VAD não tomar o eco do TTS pelo comando.
                        delay(config.reopenMicDelayMs)
                        drainAudio(audio)
                    }
                    if (focused) cues.onWake()
                    _state.value = AssistantState.Capturing()
                    captureCommand(vad!!, audio, fromBacklog).also { heard ->
                        capture.set(Attr.SPEECH_DETECTED, heard != null)
                        capture.set(Attr.AUDIO_MS, (heard?.size ?: 0).toLong() * 1000 / STT_SAMPLE_RATE)
                        capture.set(Attr.RESULT, if (heard == null) StageResult.NO_SPEECH else StageResult.OK)
                    }
                }
                vad?.close()
                vad = null
                closeMic(audio)
                if (utterance == null) {
                    trace.outcome(TurnOutcome.NO_SPEECH)
                    warn(NOTICE_NO_SPEECH, tone = focused)
                    return@coroutineScope null
                }
                _state.value = AssistantState.Transcribing
                val transcript = trace.span.stage(SpanOp.STT) { stt ->
                    val whisper = loading.await().getOrThrow()
                    stt.set(Attr.STT_ENGINE, if (whisper is FallbackSpeechRecognizer) SttEngine.LITELLM else SttEngine.ON_DEVICE)
                    stt.set(Attr.AUDIO_MS, utterance.size.toLong() * 1000 / STT_SAMPLE_RATE)
                    val text = try {
                        whisper.transcribe(utterance, STT_SAMPLE_RATE).trim()
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        trace.report(ErrorCategory.STT, TelemetryEvent.STT_FAILED, e)
                        throw e
                    }
                    val fellBack = whisper.notice != null
                    stt.set(Attr.STT_FALLBACK, fellBack)
                    stt.set(Attr.RESULT, if (text.isEmpty()) StageResult.EMPTY else StageResult.OK)
                    if (fellBack) telemetry.event(TelemetryEvent.STT_FALLBACK)
                    // Ex.: o servidor falhou e valeu a transcrição do aparelho (sem tom: não é erro).
                    whisper.notice?.let { _notice.value = it }
                    text
                }
                if (transcript.isEmpty()) {
                    trace.outcome(TurnOutcome.EMPTY_TRANSCRIPT)
                    warn(NOTICE_EMPTY_TRANSCRIPT, tone = focused)
                    return@coroutineScope null
                }
                trace.commandReady()
                transcript
            } finally {
                vad?.close()
                // Ainda carregando: o loader fecha o que criar depois do cancelamento.
                loading.cancel()
                recognizer?.close()
            }
        }

    /**
     * Mostra a fala transcrita no composer por [AssistantConfig.voiceDraftHoldMs] antes do envio
     * automático (a mensagem entra na conversa em [converse], que limpa o rascunho).
     */
    private suspend fun showVoiceDraft(text: String) {
        _voiceDraft.value = text
        if (config.voiceDraftHoldMs > 0) delay(config.voiceDraftHoldMs)
    }

    /** VAD sobre o mesmo fluxo de áudio; devolve o comando ou `null` se ninguém falou. */
    private suspend fun captureCommand(
        vad: VoiceActivityDetector,
        audio: Channel<FloatArray>,
        fromBacklog: Boolean,
        noSpeechMs: Long = config.noSpeechTimeoutMs,
        maxCaptureMs: Long = config.maxCaptureMs,
        onSpeech: () -> Unit = { _state.value = AssistantState.Capturing(speechDetected = true) },
    ): FloatArray? {
        vad.reset()
        // Invocação: o áudio acumulado durante a carga é processado, mas o prazo vale do bipe.
        // O backlog é só o que está de fato no canal (limitado a AUDIO_BUFFER_CHUNKS blocos).
        val backlog = if (fromBacklog) queuedSamples.get().coerceAtLeast(0) else 0L
        val noSpeechLimit = samplesFor(noSpeechMs) + backlog
        val captureLimit = samplesFor(maxCaptureMs) + backlog
        var heard = 0L
        var started = false
        while (true) {
            val samples = audio.receive()
            queuedSamples.addAndGet(-samples.size.toLong())
            heard += samples.size
            for (event in vad.accept(samples)) {
                when (event) {
                    VadEvent.SpeechStarted -> if (!started) {
                        started = true
                        onSpeech()
                    }
                    is VadEvent.SpeechEnded -> return event.utterance
                }
            }
            if (!started && heard >= noSpeechLimit) return null
            if (heard >= captureLimit) {
                return vad.flush().filterIsInstance<VadEvent.SpeechEnded>().lastOrNull()?.utterance
            }
        }
    }

    // ---------------------------------------------------------------- LLM + TTS

    /** Como terminou um trecho falado do turno (o turno pode ter vários, separados pela confirmação). */
    private sealed interface SegmentEnd {
        /** Resposta final (ou fim por limite/erro já tratado). */
        data object Done : SegmentEnd

        /** O pedido exige desbloqueio: a frase foi dita e o pedido fica pendente; [cardId] = cartão da volta. */
        class Unlock(val reason: String, val cardId: Long) : SegmentEnd

        /** Ações sensíveis esperando o "sim": a pergunta foi dita; [approved] é a volta inteira. */
        class Confirm(val approved: Approved) : SegmentEnd
    }

    /** Volta de ferramentas esperando (ou com) o "sim", e o cartão dela na tela. */
    private class Approved(val calls: List<ToolCall>, val cardId: Long)

    /** Fala fora da resposta na fila do TTS; [show] = a caixa intermediária aparece quando a fala entra. */
    private class Spoken(val text: String, val show: Boolean)

    /**
     * [speak]: fala a resposta e toca o tom de erro nas falhas (só pedido por voz com foco).
     * [modality]: como o pedido chegou (vai para o pedido pendente e decide a janela de
     * confirmação). [audio]: canal do microfone da sessão (confirmação por voz); `null` sem sessão.
     * [resume]: retomada do pedido pendente depois do desbloqueio (ADR 0026).
     */
    private suspend fun converse(
        text: String,
        speak: Boolean,
        modality: InputModality,
        audio: Channel<FloatArray>? = null,
        resume: PendingUnlock? = null,
        trace: TurnTrace,
    ) {
        val current = settings()
        _voiceDraft.value = null // o rascunho vira a mensagem do turno: um só envio
        addMessage(MessageRole.USER, text)
        if (!current.isConfigured) {
            trace.outcome(TurnOutcome.NOT_CONFIGURED)
            warn(NOTICE_NOT_CONFIGURED, tone = speak)
            return
        }
        if (resume != null) {
            trace.span.set(Attr.PENDING_AGE_MS, (clock() - resume.createdAtMs).coerceAtLeast(0))
        }
        // Pedido novo: o que esperava desbloqueio perde a vez (nunca é retomado depois de outro).
        if (resume == null) clearPending()
        // Lido a cada interação: bloquear no meio de uma conversa já corta o contexto anterior.
        val locked = runCatching { deviceLock.isLocked() }.getOrDefault(true)
        if (resume != null && locked) {
            // Defesa: a retomada só roda desbloqueada (o modo vem do aparelho, não do aviso).
            trace.outcome(TurnOutcome.UNLOCK_NOT_CONFIRMED)
            telemetry.event(TelemetryEvent.UNLOCK_NOT_CONFIRMED)
            warn(NOTICE_UNLOCK_NOT_CONFIRMED, tone = speak)
            return
        }
        var period: Long? = null
        val context = if (locked) {
            // Outro período de bloqueio (desbloqueou ou apagou a tela desde a última troca
            // bloqueada, mesmo sem interagir): o contexto bloqueado antigo não passa adiante.
            period = runCatching { deviceLock.lockPeriod() }.getOrNull()
            if (period == null || period != lockedPeriod) {
                resetLockedContext()
                lockedPeriod = period
            }
            lockedHistory
        } else {
            resetLockedContext()
            history
        }
        val epoch = lockedEpoch

        // Ferramentas (ADRs 0024/0026): perfil e política pelo estado do aparelho, a cada turno.
        val mode = if (locked) AgentMode.LOCKED else AgentMode.UNLOCKED
        val turn = AgentTurn(
            mode = mode,
            baseUrl = current.baseUrl,
            profile = AgentProfiles.resolve(current, mode),
            lockedReversibleWrites = current.agent.lockedReversibleWrites,
            unlockedForPending = resume != null,
        )
        val tools = if (turn.profile.toolsEnabled) {
            runCatching { agentTools.definitions(turn) }.onFailure {
                log("Ferramentas indisponíveis", it)
                telemetry.error(ErrorCategory.TOOL_DEFINITIONS, it)
            }.getOrDefault(emptyList())
        } else {
            emptyList()
        }
        trace.span.set(Attr.SPEAK, speak)
        trace.span.set(Attr.LOCKED, locked)
        trace.span.set(Attr.TOOLS_ENABLED, turn.profile.toolsEnabled)
        trace.span.set(Attr.TOOLS_OFFERED, tools.size)
        val agentContext = if (turn.profile.toolsEnabled) {
            VoiceSystemPrompt.AgentContext(
                locked = locked,
                homeAssistant = tools.any { it is ToolDefinition.Mcp },
                webSearch = tools.any { it is ToolDefinition.Function && it.name == ToolRegistry.WEB_SEARCH },
                requestUnlock = tools.any { it is ToolDefinition.Function && it.name == ToolRegistry.REQUEST_UNLOCK },
                lockedReversibleWrites = turn.lockedReversibleWrites,
                resumedAfterUnlock = resume != null,
            )
        } else {
            null
        }
        val llmConfig = LlmConfig(
            baseUrl = current.baseUrl,
            model = turn.profile.model,
            apiKey = turn.profile.apiKey.ifBlank { null },
            systemPrompt = VoiceSystemPrompt.compose(current.systemPrompt, agentContext),
            turnBudgetMs = config.replyTimeoutMs,
            sessionId = if (locked) lockedSessionId else conversationSessionId,
        )

        val request = context.messages() + ChatMessage(ConversationHistory.ROLE_USER, text)
        _state.value = AssistantState.Thinking

        // Texto do turno para o histórico/contexto do LLM: o mesmo de antes da issue #80 (texto do
        // modelo nas voltas + frases fixas que fecham o turno). Frases de espera/retry/avisos e
        // cartões de ação nunca entram; a tela mostra o turno em itens separados (ADR 0030).
        val reply = StringBuilder()
        var completed = false
        var failure: Throwable? = null
        var deniedTools = false
        var ttsError: String? = null
        // Estado do laço, que atravessa os trechos (a confirmação divide o turno em dois ou mais).
        val transcript = request.toMutableList()
        var toolRounds = 0
        var waitSpoken = false
        var separate = false
        var segmentEnd: SegmentEnd = SegmentEnd.Done
        // Telemetria do turno (contagens e latências; nada de conteúdo).
        var llmRequests = 0
        var retries = 0
        var confirmDenied = false
        var firstTokenMs: Long? = null
        val llmStartedAt = clock()
        val toolTraces = HashMap<String, ToolTrace>()

        // ---- itens da tela (issue #80). Tudo aqui roda no dispatcher de [scope] (uma thread).
        // Bolha de texto da volta atual: nasce vazia (pontinhos) e vira fala intermediária se a
        // volta terminar pedindo ferramentas, ou fica como resposta final.
        var bubbleId: Long? = null
        val bubbleText = StringBuilder()
        val cards = mutableListOf<Long>()

        fun openBubble() {
            if (bubbleId != null) return
            bubbleText.clear()
            bubbleId = addMessage(MessageRole.ASSISTANT, "", MessageStatus.STREAMING)
        }

        fun appendBubble(delta: String) {
            openBubble()
            bubbleText.append(delta)
            bubbleId?.let { id -> updateMessage(id, bubbleText.toString(), MessageStatus.STREAMING) }
        }

        /** Fecha a bolha da volta como [kind]/[status]; vazia some da tela. */
        fun closeBubble(kind: MessageKind, status: MessageStatus) {
            val id = bubbleId ?: return
            bubbleId = null
            val shown = bubbleText.toString()
            if (shown.isBlank()) {
                removeMessage(id)
            } else {
                _messages.value = _messages.value.map { if (it.id == id) it.copy(text = shown, status = status, kind = kind) else it }
            }
        }

        /** Fala intermediária em caixa própria; a bolha vazia (pontinhos) continua por último. */
        fun addInterim(phrase: String) {
            val shown = phrase.trim()
            if (shown.isEmpty()) return
            val placeholder = bubbleId?.takeIf { bubbleText.isEmpty() }
            if (placeholder != null) {
                removeMessage(placeholder)
                bubbleId = null
            }
            addMessage(MessageRole.ASSISTANT, shown, MessageStatus.DONE, MessageKind.INTERIM)
            if (placeholder != null) openBubble()
        }

        /** Frase fixa que fecha o turno (desbloqueio, limite, "não vou fazer"): resposta final. */
        fun finalPhrase(phrase: String) {
            closeBubble(MessageKind.INTERIM, MessageStatus.DONE)
            appendBubble(phrase)
        }

        fun addCard(calls: List<ToolCall>, assessments: List<ToolAssessment>, state: ToolActivityState): Long {
            val activities = calls.zip(assessments).map { (call, assessment) ->
                ToolActivity(ToolPolicy.actionLabel(assessment.info, ToolGuard.parseArguments(call.arguments)), state)
            }
            return addMessage(MessageRole.ASSISTANT, "", MessageStatus.DONE, MessageKind.ACTIONS, activities).also { cards += it }
        }

        fun summarize() {
            trace.span.set(Attr.LLM_REQUESTS, llmRequests)
            trace.span.set(Attr.TOOL_ROUNDS, toolRounds)
            trace.span.set(Attr.RETRY_COUNT, retries)
            firstTokenMs?.let { trace.span.set(Attr.FIRST_TOKEN_MS, it) }
        }
        // A fala da resposta completa pode virar cauda (ADR 0031) só numa sessão de escuta que
        // continua depois do turno: é ela que reabre o KWS e aceita o próximo pedido.
        val tailAllowed = speak && audio != null && !oneShot && session?.isActive == true
        var releasedToTail = false

        fun onRetry(spoken: Channel<Spoken>): (RetryNotice) -> Unit = { retry ->
            retries++
            telemetry.event(
                TelemetryEvent.LLM_RETRY,
                TelemetryAttrs.of {
                    put(Attr.ATTEMPT, retry.attempt)
                    put(Attr.DELAY_MS, retry.delayMs)
                },
            )
            // Espera de retry (ADR 0020): avisa na tela só se for perceptível (> 2 s).
            if (retry.delayMs > RETRY_NOTICE_UI_MS) _notice.value = NOTICE_RETRYING
            // Voz: só se a espera for longa (> 4 s); a caixa aparece quando a fala entra na fila.
            if (speak && retry.delayMs > RETRY_NOTICE_SPOKEN_MS) spoken.trySend(Spoken(SPOKEN_RETRYING, show = true))
        }

        suspend fun FlowCollector<String>.line(textLine: String) {
            if (reply.isNotEmpty() && !reply.endsWith("\n")) emit("\n")
            emit(textLine)
        }

        suspend fun runRound(calls: List<ToolCall>, confirmed: Boolean, cardId: Long) {
            setActions(cardId) { _, _ -> ToolActivityState.RUNNING }
            val outcomes = coroutineScope {
                calls.mapIndexed { index, call ->
                    async {
                        runTool(call, turn, confirmed, trace.span, toolTraces[call.id]).also { outcome ->
                            setActions(cardId) { i, current -> if (i == index) outcomeState(outcome) else current }
                        }
                    }
                }.awaitAll()
            }
            calls.zip(outcomes).forEach { (call, outcome) ->
                if (outcome.denied) deniedTools = true
                transcript += ChatMessage(ChatMessage.ROLE_TOOL, outcome.content, toolCallId = call.id)
            }
        }

        /**
         * Um trecho: [approved] = volta que esperava o "sim" (executa e segue o laço). Cada volta é
         * um request em streaming; o texto vai para a tela e o TTS; `tool_calls` passam pela
         * guarda: executam, pedem desbloqueio (fim do turno) ou pedem confirmação (fim do trecho).
         */
        fun segment(spoken: Channel<Spoken>, approved: Approved?, notConfirmed: Boolean): Flow<String> = flow {
            segmentEnd = SegmentEnd.Done
            if (notConfirmed) {
                line(REPLY_NOT_CONFIRMED)
                finalPhrase(REPLY_NOT_CONFIRMED)
                return@flow
            }
            if (approved != null) {
                runRound(approved.calls, confirmed = true, cardId = approved.cardId)
                separate = true
            }
            while (true) {
                val roundText = StringBuilder()
                var calls: List<ToolCall> = emptyList()
                openBubble()
                llmRequests++
                val llm = trace.span.child(SpanOp.LLM)
                llm.set(Attr.ROUND, llmRequests)
                val requestStartedAt = clock()
                val retriesBefore = retries
                var firstToken = false
                try {
                    chatClient.streamEvents(llmConfig, transcript.toList(), tools, onRetry(spoken)).collect { event ->
                        when (event) {
                            is ChatEvent.Text -> {
                                if (!firstToken && event.delta.isNotEmpty()) {
                                    firstToken = true
                                    llm.set(Attr.FIRST_TOKEN_MS, clock() - requestStartedAt)
                                    if (firstTokenMs == null) firstTokenMs = clock() - llmStartedAt
                                }
                                if (separate && event.delta.isNotEmpty()) {
                                    separate = false
                                    if (reply.isNotEmpty()) emit("\n")
                                }
                                roundText.append(event.delta)
                                if (event.delta.isNotEmpty()) appendBubble(event.delta)
                                emit(event.delta)
                            }
                            is ChatEvent.ToolCalls -> calls = event.calls
                        }
                    }
                } catch (e: Throwable) {
                    val result = spanResultOf(e)
                    llm.set(Attr.RETRY_COUNT, retries - retriesBefore)
                    llm.set(Attr.RESULT, if (e is LlmException.Http && e.isBudgetExceeded) StageResult.BUDGET else result.stageResult)
                    if (result == SpanResult.ERROR) describeLlmFailure(llm, e)
                    llm.finish(result)
                    throw e
                }
                llm.set(Attr.RETRY_COUNT, retries - retriesBefore)
                llm.set(Attr.TOOL_CALLS, calls.size)
                llm.set(Attr.RESULT, StageResult.OK)
                llm.finish(SpanResult.OK)
                if (calls.isEmpty()) break
                // O texto antes das ferramentas é um preâmbulo: caixa de fala intermediária.
                closeBubble(MessageKind.INTERIM, MessageStatus.DONE)
                if (toolRounds >= config.maxToolRounds) {
                    log("Limite de ${config.maxToolRounds} voltas de ferramentas atingido", null)
                    telemetry.event(TelemetryEvent.TOOL_LIMIT, TelemetryAttrs.of { put(Attr.TOOL_ROUNDS, toolRounds) })
                    line(REPLY_TOOL_LIMIT)
                    finalPhrase(REPLY_TOOL_LIMIT)
                    break
                }
                toolRounds++
                val assessments = calls.map { call ->
                    runCatching { agentTools.assess(call, turn) }.getOrElse {
                        log("Avaliação da ferramenta falhou: ${call.name.take(80)}", it)
                        telemetry.error(ErrorCategory.TOOL_ASSESS, it)
                        ToolAssessment(ToolInfo(call.name, ToolTarget.Unknown, ToolRisk.SENSITIVE), ToolDecision.Deny(ToolMessages.UNKNOWN_TOOL))
                    }.also { assessment -> toolTraces[call.id] = ToolTrace.of(assessment) }
                }
                transcript += ChatMessage(ConversationHistory.ROLE_ASSISTANT, roundText.toString(), toolCalls = calls)
                // Bloqueado e o pedido precisa de mais: nada desta volta executa; vira o pedido pendente.
                val unlock = assessments.firstNotNullOfOrNull { it.decision as? ToolDecision.RequireUnlock }
                if (unlock != null) {
                    log("Pedido exige desbloqueio (${assessments.joinToString { it.info.risk.name }})", null)
                    telemetry.event(TelemetryEvent.UNLOCK_REQUIRED, TelemetryAttrs.of { put(Attr.TOOL_CALLS, calls.size) })
                    val cardId = addCard(calls, assessments, ToolActivityState.AWAITING_UNLOCK)
                    val phrase = ToolPolicy.unlockPhrase(unlock.reason)
                    line(phrase)
                    finalPhrase(phrase)
                    segmentEnd = SegmentEnd.Unlock(unlock.reason, cardId)
                    break
                }
                // Sensível desbloqueado: pergunta e espera o "sim" antes de executar a volta inteira.
                val confirmations = assessments.mapNotNull { (it.decision as? ToolDecision.RequireConfirmation)?.action }
                if (confirmations.isNotEmpty()) {
                    log("Ação sensível: pedindo confirmação por voz", null)
                    val cardId = addCard(calls, assessments, ToolActivityState.AWAITING_CONFIRMATION)
                    val question = ToolPolicy.confirmationQuestion(confirmations)
                    line(question)
                    addInterim(question)
                    segmentEnd = SegmentEnd.Confirm(Approved(calls, cardId))
                    break
                }
                if (speak && !waitSpoken && roundText.isBlank()) {
                    waitSpoken = true
                    val phrase = waitPhrase(calls)
                    spoken.trySend(Spoken(phrase, show = false))
                    addInterim(phrase) // na hora, antes do cartão (a fala sai na mesma ordem)
                }
                runRound(calls, confirmed = false, cardId = addCard(calls, assessments, ToolActivityState.RUNNING))
                if (roundText.isNotBlank()) separate = true
            }
        }

        /**
         * Fala (ou só coleta) um trecho; `true` = terminou inteiro, sem erro nem cancelamento. Com
         * [tailAllowed], a resposta final (não a pergunta de confirmação nem o pedido de desbloqueio,
         * que esperam a fala acabar) libera o turno assim que o texto chega inteiro: a fala restante
         * vira a cauda ([beginTail]).
         */
        suspend fun play(approved: Approved?, notConfirmed: Boolean = false): Boolean {
            var done = false
            val textReady = CompletableDeferred<Unit>()
            _state.value = AssistantState.Thinking
            // Falas fora da resposta (aviso de retry, frase de espera das ferramentas): mesma fila do
            // TTS da resposta, sem fala concorrente; aparecem como fala intermediária na tela e não
            // entram no histórico.
            val spoken = Channel<Spoken>(Channel.UNLIMITED)
            val deltas = segment(spoken, approved, notConfirmed)
                .onEach { delta ->
                    if (_notice.value == NOTICE_RETRYING) _notice.value = null
                    reply.append(delta)
                }
                .onCompletion { cause ->
                    spoken.close()
                    if (_notice.value == NOTICE_RETRYING) _notice.value = null
                    when (cause) {
                        null -> {
                            done = true
                            textReady.complete(Unit)
                            // O texto do turno chegou inteiro (a fala pode seguir): vale para o
                            // contexto mesmo se cancelarem durante a fala. A pergunta de confirmação não.
                            if (segmentEnd !is SegmentEnd.Confirm) completed = true
                        }
                        is CancellationException -> Unit
                        else -> failure = cause
                    }
                }
            if (speak) {
                val tts = trace.span.child(SpanOp.TTS)
                val ttsStartedAt = clock()
                val ttsErrorBefore = ttsError
                // Erros do TTS: coletor fora do turno, que passa para a cauda se a fala continuar.
                val watch = TtsErrorWatch()
                val errors = scope.launch(start = CoroutineStart.UNDISPATCHED) {
                    synthesizer.events.filterIsInstance<TtsEvent.Error>().collect { e ->
                        if (watch.message == null) watch.message = e.message
                        if (!releasedToTail && ttsError == null) ttsError = e.message
                    }
                }
                var audioStarted = false
                fun onFirstAudio() {
                    if (audioStarted) return
                    audioStarted = true
                    tts.set(Attr.FIRST_AUDIO_MS, clock() - ttsStartedAt)
                    trace.firstAudio()
                }
                coroutineScope {
                    val watchers = launch(start = CoroutineStart.UNDISPATCHED) {
                        synthesizer.isSpeaking.first { it }
                        onFirstAudio()
                        if (_state.value == AssistantState.Thinking) _state.value = AssistantState.Speaking
                    }
                    val extra = spoken.receiveAsFlow().map { item ->
                        if (item.show) addInterim(item.text)
                        item.text
                    }
                    val speech = streamingTts.speak(merge(extra, deltas))
                    try {
                        if (tailAllowed) {
                            select<Unit> {
                                speech.onJoin { }
                                textReady.onAwait { }
                            }
                            if (!speech.isCompleted && done && failure == null && segmentEnd == SegmentEnd.Done) {
                                releasedToTail = true
                                // A cauda relata os erros do TTS desta fala (inclusive os de antes).
                                ttsError = null
                                val echoRisk = config.wakeEchoTerms.any { reply.contains(it, ignoreCase = true) }
                                beginTail(speech, echoRisk, errors, watch)
                                // O span do TTS cobre a fala até o texto completar; a cauda segue fora do turno
                                // (1º áudio depois disso não é medido).
                                if (synthesizer.isSpeaking.value) onFirstAudio()
                                tts.set(Attr.TTS_ERROR, false)
                                tts.set(Attr.RESULT, StageResult.OK)
                                tts.finish(SpanResult.OK)
                                return@coroutineScope
                            }
                        }
                        speech.join()
                        // Teto por frase estourou (sintetizador sem onDone): além de
                        // destravar a fala, o controlador avisa que ficou sem voz.
                        if (ttsError == null && failure == null) {
                            (streamingTts.state.value as? StreamingTtsState.Error)?.let { e ->
                                ttsError = e.message
                            }
                        }
                        val failed = ttsError != null && ttsError != ttsErrorBefore
                        tts.set(Attr.TTS_ERROR, failed)
                        tts.set(Attr.RESULT, if (failed) StageResult.ERROR else StageResult.OK)
                        tts.finish(if (failed) SpanResult.ERROR else SpanResult.OK)
                    } catch (e: Throwable) {
                        tts.set(Attr.RESULT, spanResultOf(e).stageResult)
                        tts.finish(spanResultOf(e))
                        throw e
                    } finally {
                        if (!releasedToTail && !speech.isCompleted) streamingTts.stop()
                        watchers.cancel()
                        if (!releasedToTail) errors.cancel()
                    }
                }
            } else {
                try {
                    deltas.collect { }
                } catch (e: CancellationException) {
                    throw e
                } catch (_: Exception) {
                    // Já registrado em `failure` pelo onCompletion.
                }
            }
            return done && failure == null
        }

        /** Fim do turno nos itens da tela: bolha final com [status] e cartões abertos fechados. */
        fun closeTurn(status: MessageStatus, keepCard: Long? = null) {
            closeBubble(MessageKind.REPLY, status)
            cards.filter { it != keepCard }.forEach { closeOpenActions(it, ToolActivityState.INTERRUPTED) }
        }

        var timedOut = false
        var unlock: SegmentEnd.Unlock? = null
        // Voz fixa no turno (issue #79): todas as falas até o fim do converse saem no mesmo motor.
        if (speak) synthesizer.beginTurn()
        try {
            try {
                // B2: teto para LLM travado ou TTS sem onDone (o microfone está fechado). Vale para
                // o turno inteiro, inclusive a janela de confirmação.
                val finished = withTimeoutOrNull(config.replyTimeoutMs) {
                    var approved: Approved? = null
                    while (true) {
                        if (!play(approved)) break
                        when (val end = segmentEnd) {
                            SegmentEnd.Done -> {
                                completed = true
                                break
                            }
                            is SegmentEnd.Unlock -> {
                                unlock = end
                                completed = true
                                break
                            }
                            is SegmentEnd.Confirm -> {
                                val answer = confirmByVoice(cue = speak, allowed = speak || modality == InputModality.TEXT, sessionAudio = audio, trace = trace)
                                log("Confirmação por voz: $answer", null)
                                if (answer.approved) {
                                    approved = end.approved
                                } else {
                                    // "Não", silêncio ou ambíguo: nada da volta executa e o turno termina.
                                    confirmDenied = true
                                    closeOpenActions(end.approved.cardId, ToolActivityState.DECLINED)
                                    approved = null
                                    if (!play(null, notConfirmed = true)) break
                                    completed = true
                                    break
                                }
                            }
                        }
                    }
                    true
                }
                timedOut = finished == null
            } catch (e: CancellationException) {
                summarize()
                // Cancelado: se o texto já tinha chegado inteiro, a troca vale para o contexto.
                if (completed) {
                    closeTurn(MessageStatus.DONE)
                    finishReply(text, reply.toString(), locked && epoch == lockedEpoch)
                } else {
                    closeTurn(MessageStatus.INTERRUPTED)
                }
                throw e
            }

            summarize()
            if (timedOut) {
                log("Resposta passou de ${config.replyTimeoutMs} ms", null)
                trace.outcome(TurnOutcome.TIMEOUT)
                telemetry.event(TelemetryEvent.LLM_TIMEOUT, TelemetryAttrs.of { put(Attr.LLM_REQUESTS, llmRequests) })
                if (completed) {
                    closeTurn(MessageStatus.DONE)
                    finishReply(text, reply.toString(), locked && epoch == lockedEpoch)
                } else {
                    closeTurn(MessageStatus.INTERRUPTED)
                }
                warn(NOTICE_REPLY_TIMEOUT, tone = speak)
                return
            }
            val error = failure
            when {
                error != null -> {
                    closeTurn(MessageStatus.FAILED)
                    logLlmFailure(error)
                    trace.outcome(TurnOutcome.LLM_ERROR)
                    telemetry.event(TelemetryEvent.LLM_FAILED, llmFailureAttrs(error))
                    if (error !is LlmException) trace.report(ErrorCategory.LLM, null, error)
                    warn(llmErrorMessage(error), tone = speak)
                    // Orçamento do mês esgotado (HTTP 422 budget_exceeded): não passa com o tempo,
                    // então o aviso também é falado (e aparece como fala intermediária).
                    if (speak && error is LlmException.Http && error.isBudgetExceeded) {
                        addMessage(MessageRole.ASSISTANT, SPOKEN_BUDGET_EXCEEDED, MessageStatus.DONE, MessageKind.INTERIM)
                        speakNotice(SPOKEN_BUDGET_EXCEEDED)
                    }
                }
                !completed -> {
                    trace.outcome(TurnOutcome.CANCELLED)
                    closeTurn(MessageStatus.INTERRUPTED)
                }
                reply.isBlank() -> {
                    trace.outcome(TurnOutcome.EMPTY_REPLY)
                    closeTurn(MessageStatus.DONE)
                    warn(NOTICE_EMPTY_REPLY, tone = speak)
                }
                else -> {
                    trace.outcome(
                        when {
                            unlock != null -> TurnOutcome.UNLOCK_REQUIRED
                            confirmDenied -> TurnOutcome.CONFIRM_DENIED
                            else -> TurnOutcome.COMPLETED
                        },
                    )
                    ttsError?.let { telemetry.event(TelemetryEvent.TTS_FAILED) }
                    val pending = unlock
                    closeTurn(MessageStatus.DONE, keepCard = pending?.cardId)
                    finishReply(text, reply.toString(), locked && epoch == lockedEpoch)
                    pending?.let { createPending(text, it.reason, period, it.cardId, modality) }
                    if (deniedTools && _notice.value == null) _notice.value = NOTICE_TOOL_DENIED
                    ttsError?.let { warn("Sem voz: $it", tone = speak) }
                }
            }
        } finally {
            // Com a fala em cauda, o turno de voz só fecha quando ela acabar (endVoiceTurn).
            if (speak && !releasedToTail) synthesizer.endTurn()
        }
    }

    /**
     * Confirmação por voz (ADR 0026): a pergunta já foi falada; espera a cauda do TTS
     * ([AssistantConfig.reopenMicDelayMs]), reabre o microfone sem wake word e dá
     * [AssistantConfig.confirmWindowMs] para começar a responder. O "sim"/"não" é transcrito pelo
     * Whisper **do aparelho** e lido por [VoiceConfirmation] (só resposta curta reconhecida).
     * Pedido por voz sem foco de áudio na sessão (ligação), microfone indisponível ou falha =
     * [ConfirmationAnswer.SILENCE]. Pedido digitado ([allowed] sem [cue]): a pergunta fica só na
     * tela e a janela abre sem bipe (ADR 0031); sem sessão, abre o microfone só para ela.
     */
    private suspend fun confirmByVoice(cue: Boolean, allowed: Boolean, sessionAudio: Channel<FloatArray>?, trace: TurnTrace): ConfirmationAnswer {
        val span = trace.span.child(SpanOp.CONFIRM)
        confirmFailed = false
        try {
            val answer = confirmByVoiceUntraced(cue, allowed, sessionAudio)
            val code = if (confirmFailed) {
                ConfirmAnswerCode.ERROR
            } else {
                when (answer) {
                    ConfirmationAnswer.YES -> ConfirmAnswerCode.YES
                    ConfirmationAnswer.NO -> ConfirmAnswerCode.NO
                    ConfirmationAnswer.AMBIGUOUS -> ConfirmAnswerCode.AMBIGUOUS
                    ConfirmationAnswer.SILENCE -> ConfirmAnswerCode.SILENCE
                }
            }
            span.set(Attr.CONFIRM_ANSWER, code)
            span.set(Attr.RESULT, if (confirmFailed) StageResult.ERROR else StageResult.OK)
            span.finish(if (confirmFailed) SpanResult.ERROR else SpanResult.OK)
            telemetry.event(TelemetryEvent.CONFIRM_ANSWERED, TelemetryAttrs.of { put(Attr.CONFIRM_ANSWER, code) })
            return answer
        } catch (e: Throwable) {
            span.set(Attr.RESULT, spanResultOf(e).stageResult)
            span.finish(spanResultOf(e))
            throw e
        }
    }

    /** A última confirmação falhou por exceção (telemetria: erro, não silêncio); só no dispatcher de [scope]. */
    private var confirmFailed = false

    private suspend fun confirmByVoiceUntraced(cue: Boolean, allowed: Boolean, sessionAudio: Channel<FloatArray>?): ConfirmationAnswer {
        val speak = cue
        if (sessionAudio != null && !allowed) return ConfirmationAnswer.SILENCE
        if (sessionAudio == null && session?.isActive == true) return ConfirmationAnswer.SILENCE
        val audio = sessionAudio ?: Channel(
            capacity = AUDIO_BUFFER_CHUNKS,
            onBufferOverflow = BufferOverflow.DROP_OLDEST,
            onUndeliveredElement = { dropped -> queuedSamples.addAndGet(-dropped.size.toLong()) },
        )
        return try {
            coroutineScope {
                var recognizer: SpeechRecognizer? = null
                val loading = async { runCatching { engineLoader.loadLocalRecognizer().also { recognizer = it } } }
                var vad: VoiceActivityDetector? = null
                try {
                    vad = engineLoader.loadVad()
                    delay(config.reopenMicDelayMs) // cauda do alto-falante: o eco não entra na janela
                    closeMic(audio) // descarta qualquer resto
                    openMic(audio)
                    _state.value = AssistantState.Confirming()
                    if (speak) cues.onWake()
                    // Prazo também no relógio: microfone que não entrega áudio não segura o turno.
                    val utterance = withTimeoutOrNull(config.confirmWindowMs + config.confirmMaxAnswerMs + CONFIRM_CLOCK_SLACK_MS) {
                        captureCommand(
                            vad,
                            audio,
                            fromBacklog = false,
                            noSpeechMs = config.confirmWindowMs,
                            maxCaptureMs = config.confirmWindowMs + config.confirmMaxAnswerMs,
                            onSpeech = { _state.value = AssistantState.Confirming(speechDetected = true) },
                        )
                    }
                    closeMic(audio)
                    if (utterance == null) return@coroutineScope ConfirmationAnswer.SILENCE
                    _state.value = AssistantState.Transcribing
                    val whisper = loading.await().getOrThrow()
                    VoiceConfirmation.parse(whisper.transcribe(utterance, STT_SAMPLE_RATE))
                } finally {
                    vad?.close()
                    loading.cancel()
                    recognizer?.close()
                    closeMic(audio)
                }
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            log("Confirmação por voz falhou", e)
            confirmFailed = true
            reportFailure(ErrorCategory.CONFIRM, TelemetryEvent.CONFIRM_FAILED, e)
            ConfirmationAnswer.SILENCE
        }
    }

    /** Executa um pedido de ferramenta com o teto [AssistantConfig.toolTimeoutMs]; nunca lança (exceto cancelamento). */
    private suspend fun runTool(
        call: ToolCall,
        turn: AgentTurn,
        confirmed: Boolean,
        parent: TelemetrySpan,
        info: ToolTrace?,
    ): ToolOutcome {
        val span = parent.child(SpanOp.TOOL)
        val toolTrace = info ?: ToolTrace.UNKNOWN
        span.set(Attr.TOOL_RISK, toolTrace.risk)
        span.set(Attr.TOOL_TARGET, toolTrace.target)
        span.set(Attr.TOOL_DECISION, toolTrace.decision)
        span.set(Attr.TOOL_CONFIRMED, confirmed)
        val toolAttrs = TelemetryAttrs.of {
            put(Attr.TOOL_RISK, toolTrace.risk)
            put(Attr.TOOL_TARGET, toolTrace.target)
            put(Attr.TOOL_DECISION, toolTrace.decision)
        }
        var result = StageResult.OK
        try {
            return (
                withTimeoutOrNull(config.toolTimeoutMs) { agentTools.run(call, turn, confirmed) }
                    ?: ToolOutcome(ToolMessages.TIMEOUT, isError = true).also {
                        log("Ferramenta passou de ${config.toolTimeoutMs} ms: ${call.name.take(80)}", null)
                        result = StageResult.TIMEOUT
                        telemetry.event(TelemetryEvent.TOOL_TIMEOUT, toolAttrs)
                    }
                ).also { outcome ->
                if (result == StageResult.OK && outcome.denied) {
                    result = StageResult.DENIED
                    telemetry.event(TelemetryEvent.TOOL_DENIED, toolAttrs)
                } else if (result == StageResult.OK && outcome.isError) {
                    result = StageResult.ERROR
                    telemetry.event(TelemetryEvent.TOOL_FAILED, toolAttrs)
                }
            }
        } catch (e: CancellationException) {
            result = StageResult.CANCELLED
            throw e
        } catch (e: Exception) {
            log("Ferramenta falhou: ${call.name.take(80)}", e)
            result = StageResult.ERROR
            reportFailure(ErrorCategory.TOOL_RUN, TelemetryEvent.TOOL_FAILED, e, toolAttrs)
            return ToolOutcome("Erro ao executar a ferramenta.", isError = true)
        } finally {
            span.set(Attr.RESULT, result)
            span.finish(
                when (result) {
                    StageResult.OK, StageResult.DENIED -> SpanResult.OK
                    StageResult.TIMEOUT -> SpanResult.TIMEOUT
                    StageResult.CANCELLED -> SpanResult.CANCELLED
                    else -> SpanResult.ERROR
                },
            )
        }
    }

    /** Fala um aviso curto fora da resposta (com teto, para não segurar o turno). */
    private suspend fun speakNotice(text: String) {
        val job = streamingTts.speak(flowOf(text))
        try {
            if (withTimeoutOrNull(SPOKEN_NOTICE_TIMEOUT_MS) { job.join() } == null) streamingTts.stop()
        } finally {
            if (!job.isCompleted) streamingTts.stop()
        }
    }

    /** Aviso na tela e, no caminho de voz, o tom de erro (falha não fica muda). */
    private fun warn(message: String, tone: Boolean) {
        _notice.value = message
        if (tone) cues.onError()
    }

    /** A troca vai para o contexto do LLM: só a pergunta e o texto do turno (nunca falas/cartões). */
    private fun finishReply(user: String, reply: String, locked: Boolean) {
        history.add(user, reply)
        if (locked) lockedHistory.add(user, reply)
    }

    private fun removeMessage(id: Long) {
        _messages.value = _messages.value.filterNot { it.id == id }
    }

    private fun addMessage(
        role: MessageRole,
        text: String,
        status: MessageStatus = MessageStatus.DONE,
        kind: MessageKind = MessageKind.of(role),
        actions: List<ToolActivity> = emptyList(),
    ): Long {
        val id = nextMessageId++
        _messages.value = (_messages.value + ConversationMessage(id, role, text, status, kind, actions)).takeLast(config.maxUiMessages)
        return id
    }

    /** Muda o estado de cada ação do cartão [id]: ([índice], estado atual) → novo estado. */
    private fun setActions(id: Long, transform: (Int, ToolActivityState) -> ToolActivityState) {
        _messages.value = _messages.value.map { message ->
            if (message.id != id) {
                message
            } else {
                message.copy(actions = message.actions.mapIndexed { i, action -> action.copy(state = transform(i, action.state)) })
            }
        }
    }

    /** Fecha com [state] as ações ainda sem desfecho do cartão [id]. */
    private fun closeOpenActions(id: Long, state: ToolActivityState) {
        setActions(id) { _, current -> if (current.isOpen) state else current }
    }

    private fun updateMessage(id: Long, text: String, status: MessageStatus) {
        _messages.value = _messages.value.map { if (it.id == id) it.copy(text = text, status = status) else it }
    }

    // ---------------------------------------------------------------- microfone

    private fun openMic(audio: Channel<FloatArray>) {
        if (micOpen) return
        microphone.start { samples ->
            queuedSamples.addAndGet(samples.size.toLong())
            if (audio.trySend(samples).isFailure) {
                queuedSamples.addAndGet(-samples.size.toLong())
            }
        }
        micOpen = true
    }

    private fun closeMic(audio: Channel<FloatArray>) {
        if (micOpen) {
            microphone.stop()
            micOpen = false
        }
        drainAudio(audio)
    }

    /** Descarta o áudio enfileirado sem fechar o microfone. */
    private fun drainAudio(audio: Channel<FloatArray>) {
        while (audio.tryReceive().isSuccess) Unit // descarta o áudio antigo
        queuedSamples.set(0)
    }

    private fun samplesFor(ms: Long): Long = ms * STT_SAMPLE_RATE / 1000

    // ---------------------------------------------------------------- telemetria (ADR 0029)

    /**
     * Transação `voice.turn` de um turno. [outcome] guarda o último desfecho conhecido; [end] fecha
     * com ele (ou `cancelled`/`error` pela exceção). Só no dispatcher de [scope].
     */
    private inner class TurnTrace(trigger: TurnTrigger) {
        val span: TelemetrySpan = telemetry.startTransaction(SpanOp.VOICE_TURN).also { it.set(Attr.TRIGGER, trigger) }
        private val startedAt = clock()
        private var outcome: TurnOutcome? = null
        private var commandReadyAt: Long? = null
        private var firstAudioSeen = false

        /** A falha já foi enviada (evita duplicar no `catch` de fora). */
        private var reported = false

        fun outcome(value: TurnOutcome) {
            outcome = value
        }

        fun focus(granted: Boolean) {
            span.set(Attr.FOCUS_GRANTED, granted)
            if (!granted) telemetry.event(TelemetryEvent.AUDIO_FOCUS_DENIED)
        }

        /** Comando pronto (fim do STT): base do `lume.first_audio_ms` do turno. */
        fun commandReady() {
            commandReadyAt = clock()
        }

        fun firstAudio() {
            if (firstAudioSeen) return
            firstAudioSeen = true
            span.set(Attr.FIRST_AUDIO_MS, clock() - (commandReadyAt ?: startedAt))
        }

        /** Falha de uma etapa: evento fixo e, se inesperada, erro tratado. */
        fun report(category: ErrorCategory, event: TelemetryEvent?, e: Throwable) {
            if (reported) return
            reported = true
            reportFailure(category, event, e)
        }

        /** Exceção que encerrou o turno no `catch` de fora. */
        fun fail(category: ErrorCategory, e: Throwable) {
            outcome = TurnOutcome.ERROR
            report(category, null, e)
        }

        fun end(cause: Throwable?) {
            val final = when (cause) {
                null -> outcome ?: TurnOutcome.COMPLETED
                is kotlinx.coroutines.TimeoutCancellationException -> TurnOutcome.TIMEOUT
                is CancellationException -> TurnOutcome.CANCELLED
                else -> TurnOutcome.ERROR
            }
            span.set(Attr.OUTCOME, final)
            span.finish(
                when (final) {
                    TurnOutcome.COMPLETED, TurnOutcome.NO_SPEECH, TurnOutcome.EMPTY_TRANSCRIPT,
                    TurnOutcome.UNLOCK_REQUIRED, TurnOutcome.CONFIRM_DENIED,
                    -> SpanResult.OK
                    TurnOutcome.CANCELLED -> SpanResult.CANCELLED
                    TurnOutcome.TIMEOUT -> SpanResult.TIMEOUT
                    else -> SpanResult.ERROR
                },
            )
        }
    }

    /** Risco/destino/decisão de uma ferramenta pedida (só códigos; nunca nome ou argumentos). */
    private data class ToolTrace(val risk: ToolRiskCode, val target: ToolTargetCode, val decision: ToolDecisionCode) {
        companion object {
            val UNKNOWN = ToolTrace(ToolRiskCode.UNKNOWN, ToolTargetCode.UNKNOWN, ToolDecisionCode.ALLOW)

            fun of(assessment: ToolAssessment) = ToolTrace(
                risk = when (assessment.info.risk) {
                    ToolRisk.READ -> ToolRiskCode.READ
                    ToolRisk.READ_PRIVATE -> ToolRiskCode.READ_PRIVATE
                    ToolRisk.WRITE_REVERSIBLE -> ToolRiskCode.WRITE_REVERSIBLE
                    ToolRisk.SENSITIVE -> ToolRiskCode.SENSITIVE
                },
                target = when (assessment.info.target) {
                    is ToolTarget.Mcp -> ToolTargetCode.MCP
                    is ToolTarget.Local -> ToolTargetCode.LOCAL
                    ToolTarget.Unknown -> ToolTargetCode.UNKNOWN
                },
                decision = when (assessment.decision) {
                    ToolDecision.Allow -> ToolDecisionCode.ALLOW
                    is ToolDecision.Deny -> ToolDecisionCode.DENY
                    is ToolDecision.RequireUnlock -> ToolDecisionCode.UNLOCK
                    is ToolDecision.RequireConfirmation -> ToolDecisionCode.CONFIRM
                },
            )
        }
    }

    /**
     * Falha tratada: [event] (log fixo) sempre que houver; exceção **inesperada** (fora de rede,
     * HTTP/LLM e microfone) também vira erro tratado no Sentry, sem a mensagem original.
     */
    private fun reportFailure(
        category: ErrorCategory,
        event: TelemetryEvent?,
        e: Throwable,
        attrs: TelemetryAttrs = TelemetryAttrs.EMPTY,
    ) {
        if (e is CancellationException) return
        event?.let { telemetry.event(it, attrs) }
        if (!isExpectedFailure(e)) telemetry.error(category, e)
    }

    private fun onSurfaceFailure(message: String, e: Throwable) {
        log(message, e)
        reportFailure(ErrorCategory.SURFACE, TelemetryEvent.SURFACE_FAILED, e)
    }

    private fun describeLlmFailure(span: TelemetrySpan, e: Throwable) {
        span.set(Attr.ERROR_KIND, llmErrorKind(e))
        if (e is LlmException.Http) {
            span.set(Attr.HTTP_STATUS, e.status)
            span.set(Attr.HTTP_STATUS_CLASS, HttpStatusClass.of(e.status))
            span.set(Attr.BUDGET_EXCEEDED, e.isBudgetExceeded)
        }
    }

    /** Corpo/detalhe bruto só vai para o log em build debug; nunca para a tela. */
    private fun logLlmFailure(error: Throwable) {
        val detail = llmFailureLogDetail(error, includeBody = logLlmDiagnostics)
        log("Falha no LLM: $detail", error.takeIf { logLlmDiagnostics })
    }

    companion object {
        /** ~6 s de folga com blocos de 100 ms; além disso descarta o mais antigo. */
        private const val AUDIO_BUFFER_CHUNKS = 64

        const val NOTICE_NO_SPEECH = "Não ouvi nenhum comando."
        const val NOTICE_EMPTY_TRANSCRIPT = "Não entendi o que foi dito."
        const val NOTICE_NOT_CONFIGURED =
            "Configure a URL base e o modelo em Configurações para o assistente responder."
        const val NOTICE_EMPTY_REPLY = "O servidor não retornou texto."
        const val NOTICE_RETRYING = "Tentando de novo…"
        private const val RETRY_NOTICE_UI_MS = 2_000L
        private const val RETRY_NOTICE_SPOKEN_MS = 4_000L
        internal const val SPOKEN_RETRYING = "Tentando de novo…\n"
        const val NOTICE_REPLY_TIMEOUT = "A resposta demorou demais e foi interrompida."
        const val NOTICE_TOOL_DENIED = "Uma ferramenta pedida pelo modelo foi recusada pelo app."
        const val NOTICE_UNLOCK_EXPIRED = "O pedido que esperava o desbloqueio expirou. Repita se ainda quiser."
        const val NOTICE_UNLOCK_DISCARDED = "O pedido que esperava o desbloqueio foi descartado. Repita se ainda quiser."
        const val NOTICE_UNLOCK_NOT_CONFIRMED = "Não consegui confirmar o desbloqueio. Repita o pedido."
        const val REPLY_UNLOCK_CANCELLED = "Tudo bem, não vou fazer."
        const val REPLY_NOT_CONFIRMED = "Tudo bem, não vou fazer."
        private const val UNLOCK_POLL_MS = 100L
        private const val CONFIRM_CLOCK_SLACK_MS = 1_000L

        /** Fim do turno quando o modelo insiste em ferramentas depois de [AssistantConfig.maxToolRounds] voltas. */
        const val REPLY_TOOL_LIMIT = "Não consegui concluir o pedido com as consultas que fiz."
        const val SPOKEN_BUDGET_EXCEEDED = "O limite de uso do mês acabou. Ajuste o orçamento no servidor."
        private const val SPOKEN_NOTICE_TIMEOUT_MS = 10_000L

        /** Desfecho de uma ferramenta no cartão (sem o conteúdo do resultado). */
        internal fun outcomeState(outcome: ToolOutcome): ToolActivityState = when {
            outcome.denied -> ToolActivityState.DENIED
            outcome.content == ToolMessages.TIMEOUT -> ToolActivityState.TIMED_OUT
            outcome.isError -> ToolActivityState.FAILED
            else -> ToolActivityState.DONE
        }

        /** Frase curta falada ao receber o primeiro pedido de ferramenta do turno (sem texto antes). */
        internal fun waitPhrase(calls: List<ToolCall>): String =
            if (calls.all { it.name == ToolRegistry.WEB_SEARCH }) "Vou pesquisar.\n" else "Um momento, vou verificar.\n"

        private fun newSessionId(): String = "lume-" + UUID.randomUUID().toString()

        const val NOTICE_FOCUS_DENIED =
            "Áudio ocupado por outro app (ligação?): a resposta ficou só na tela."

        /** Detalhe do log de falhas do LLM; [includeBody] só é verdadeiro em build debug. */
        internal fun llmFailureLogDetail(error: Throwable, includeBody: Boolean): String = when (error) {
            is LlmException.Http -> buildString {
                append("HTTP ").append(error.status)
                if (includeBody && error.body.isNotBlank()) append(": ").append(error.body)
            }
            is LlmException.Protocol -> {
                val detail = error.diagnostic
                if (includeBody && !detail.isNullOrBlank()) {
                    "${error.message ?: error.javaClass.simpleName}: $detail"
                } else {
                    error.message ?: error.javaClass.simpleName
                }
            }
            else -> error.message ?: error.javaClass.simpleName
        }

        /** Falha esperada (rede, HTTP/LLM, microfone): log fixo, sem evento de erro no Sentry. */
        internal fun isExpectedFailure(e: Throwable): Boolean =
            e is LlmException || e is MicrophoneException || e is IOException

        internal fun failureKind(e: Throwable): FailureKind = when (e) {
            is MicrophoneException -> FailureKind.MICROPHONE
            is LlmException -> FailureKind.LLM
            is IOException -> FailureKind.IO
            else -> FailureKind.UNEXPECTED
        }

        internal fun llmErrorKind(e: Throwable): LlmErrorKind = when (e) {
            is LlmException.Http -> LlmErrorKind.HTTP
            is LlmException.Network -> LlmErrorKind.NETWORK
            is LlmException.Timeout -> LlmErrorKind.TIMEOUT
            is LlmException.Protocol -> LlmErrorKind.PROTOCOL
            is LlmException.Stream -> LlmErrorKind.STREAM
            else -> LlmErrorKind.OTHER
        }

        /** Atributos do `llm.failed`: tipo, status HTTP e classe, orçamento; nunca o corpo. */
        internal fun llmFailureAttrs(e: Throwable): TelemetryAttrs = TelemetryAttrs.of {
            put(Attr.ERROR_KIND, llmErrorKind(e))
            if (e is LlmException.Http) {
                put(Attr.HTTP_STATUS, e.status)
                put(Attr.HTTP_STATUS_CLASS, HttpStatusClass.of(e.status))
                put(Attr.BUDGET_EXCEEDED, e.isBudgetExceeded)
            }
        }

        fun llmErrorMessage(error: Throwable): String = when (error) {
            is LlmException.Http -> "Erro do LLM: ${error.userMessage}"
            is LlmException -> "Erro do LLM: ${error.message ?: error.javaClass.simpleName}"
            else -> "Erro do LLM: ${error.message ?: error.javaClass.simpleName}"
        }
    }
}
