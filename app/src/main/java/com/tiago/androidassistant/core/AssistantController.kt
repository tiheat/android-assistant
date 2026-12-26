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
import kotlinx.coroutines.CancellationException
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
import kotlinx.coroutines.flow.merge
import kotlinx.coroutines.flow.onCompletion
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.selects.select
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeoutOrNull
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
 * 5. Fim da fala → espera [AssistantConfig.reopenMicDelayMs] → reabre o microfone.
 *
 * Wake lock parcial e foco de áudio da wake word até voltar a escutar; sem foco
 * (ligação em curso) a resposta fica só na tela. Falhas no caminho de voz tocam um tom
 * de erro ([AudioCues.onError]) além do aviso; LLM/TTS têm teto [AssistantConfig.replyTimeoutMs].
 *
 * Decisões: sem barge-in (microfone fechado enquanto transcreve/pensa/fala, evita
 * eco do alto-falante no KWS/VAD; interrupção só por [cancelTurn]); foco de áudio
 * transitório com ducking da wake word até a volta a escutar; histórico só em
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
) {
    private val _state = MutableStateFlow<AssistantState>(AssistantState.Stopped)
    val state: StateFlow<AssistantState> = _state.asStateFlow()

    private val _messages = MutableStateFlow<List<ConversationMessage>>(emptyList())

    /** Conversa da tela (inclui a resposta em streaming). */
    val messages: StateFlow<List<ConversationMessage>> = _messages.asStateFlow()

    private val _notice = MutableStateFlow<String?>(null)

    /** Último aviso de uma interação que falhou (não para a sessão); `null` = nada. */
    val notice: StateFlow<String?> = _notice.asStateFlow()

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
            CoroutineExceptionHandler { _, e -> log("Fala interrompida por erro", e) },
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
     * sem esperar "Hey Jarvis". Sem sessão, abre uma sessão de UMA interação, que termina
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

    /** `true` se ainda falta baixar algum modelo (~108 MB quando faltam STT/VAD). */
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
        oneShot = false
        resetLockedContext()
        if (_state.value !is AssistantState.Error) _state.value = AssistantState.Stopped
    }

    /** Interrompe a interação em curso (captura, transcrição, LLM ou fala) e volta a escutar. */
    fun cancelTurn() {
        scope.launch { turn?.cancel() }
    }

    /**
     * Envia um comando por texto. Com sessão em [AssistantState.Listening] segue o
     * mesmo caminho da voz (com fala); sem sessão responde só na tela.
     */
    fun submitText(text: String) {
        val trimmed = text.trim()
        if (trimmed.isEmpty()) return
        scope.launch {
            if (session?.isActive == true) {
                if (_state.value == AssistantState.Listening) {
                    requests.trySend(Request.Text(trimmed))
                } else {
                    _notice.value = "Aguarde o fim da interação atual."
                }
                return@launch
            }
            if (turn?.isActive == true) return@launch
            turn = launch {
                try {
                    _notice.value = null
                    converse(trimmed, speak = false)
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    log("Falha na interação por texto", e)
                    _notice.value = e.message ?: e.javaClass.simpleName
                } finally {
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
                clearPending()
                _notice.value = if (pending.isExpired(clock())) NOTICE_UNLOCK_EXPIRED else NOTICE_UNLOCK_DISCARDED
                return@launch
            }
            clearPending()
            log("Desbloqueio ($source): retomando o pedido pendente", null)
            // O keyguard pode ainda estar saindo: o modo do turno vem do aparelho, não do aviso.
            val unlocked = withTimeoutOrNull(config.unlockSettleMs) {
                while (runCatching { deviceLock.isLocked() }.getOrDefault(true)) delay(UNLOCK_POLL_MS)
                true
            } != null
            if (!unlocked) {
                _notice.value = NOTICE_UNLOCK_NOT_CONFIRMED
                return@launch
            }
            if (session?.isActive == true) {
                resumeQueued = pending
                requests.trySend(Request.Resume)
            } else {
                turn?.cancelAndJoin()
                turn = launch { runResume(pending) }
            }
        }
    }

    /** Desbloqueio cancelado ou com erro no painel: fala "Tudo bem, não vou fazer" e descarta. */
    fun onUnlockCancelled() {
        scope.launch {
            if (_pendingUnlock.value == null) return@launch
            clearPending()
            addMessage(MessageRole.ASSISTANT, REPLY_UNLOCK_CANCELLED)
            if (turn?.isActive == true) return@launch // não fala por cima de outro turno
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
            _notice.value = NOTICE_UNLOCK_DISCARDED
        }
    }

    private fun createPending(text: String, reason: String, period: Long?) {
        clearPending()
        if (period == null) {
            log("Sem período de bloqueio: pedido pendente não criado", null)
            return
        }
        val now = clock()
        val pending = PendingUnlock(nextPendingId++, text, reason, period, now, now + config.pendingUnlockTtlMs)
        _pendingUnlock.value = pending
        pendingExpiry = scope.launch {
            delay(config.pendingUnlockTtlMs)
            if (_pendingUnlock.value?.id == pending.id) {
                log("Pedido pendente expirou sem desbloqueio", null)
                _pendingUnlock.value = null
                _notice.value = NOTICE_UNLOCK_EXPIRED
            }
        }
    }

    private fun clearPending() {
        pendingExpiry?.cancel()
        pendingExpiry = null
        _pendingUnlock.value = null
        resumeQueued = null
    }

    /** Retomada sem sessão de escuta (a invocação já terminou): turno com voz, sem microfone. */
    private suspend fun runResume(pending: PendingUnlock) {
        var focused = false
        try {
            _notice.value = null
            wakeLock.acquire()
            focused = audioFocus.acquire(onLost = ::cancelTurn)
            runCatching { surface.showForWake() }.onFailure { log("Painel da retomada falhou", it) }
            converse(pending.text, speak = focused, audio = null, resume = pending)
            if (!focused && _notice.value == null) _notice.value = NOTICE_FOCUS_DENIED
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            log("Retomada do pedido pendente falhou", e)
            warn(e.message ?: e.javaClass.simpleName, tone = focused)
        } finally {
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
        try {
            _state.value = AssistantState.Preparing(null)
            // Sessão inteira, inclusive Listening: a escuta contínua precisa seguir com a tela
            // apagada. Renovado em [AssistantConfig.wakeLockRefreshMs] (o lock tem teto).
            wakeLock.acquire()
            // Invocação: o microfone abre já, e o que for dito durante o preparo fica no
            // buffer para o VAD. Se precisar baixar modelos, fecha.
            if (invokePending) openMic(audio)
            engineLoader.ensureModels(
                onProgress = { progress ->
                    _state.value = AssistantState.Preparing(progress)
                    if (progress != null) closeMic(audio)
                },
                downloadMode = downloadMode,
            )
            coroutineScope {
                val failures = launch {
                    val message = microphone.failures.first()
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
            _state.value = AssistantState.Error(e.message ?: e.javaClass.simpleName)
            cues.onError()
        } finally {
            closeMic(audio)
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
                openMic(audio)
                _state.value = AssistantState.Listening
                awaitTrigger(detector, audio)
            }
            val job = launch { runInteraction(trigger, audio) }
            turn = job
            job.join()
            turn = null
            closeMic(audio)
            audioFocus.release()
            if (oneShot && !invokePending && resumeQueued == null) return // invocação atendida: solta tudo
            delay(config.reopenMicDelayMs)
        }
    }

    private sealed interface Trigger {
        class Wake(val detection: WakeWordDetection) : Trigger
        class Text(val text: String) : Trigger
        data object Invoke : Trigger
        class Resume(val pending: PendingUnlock) : Trigger
    }

    /** KWS sobre o fluxo do microfone até a wake word (ou um comando por texto). */
    private suspend fun awaitTrigger(wake: WakeWordDetector, audio: Channel<FloatArray>): Trigger {
        wake.reset()
        while (true) {
            val trigger = select<Trigger?> {
                requests.onReceive { request ->
                    when (request) {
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
        try {
            _notice.value = null
            focused = audioFocus.acquire(onLost = ::cancelTurn)
            if (!focused) log("Foco de áudio recusado", null)
            if (trigger is Trigger.Resume) {
                closeMic(audio)
                runCatching { surface.showForWake() }.onFailure { log("Painel da retomada falhou", it) }
                converse(trigger.pending.text, speak = focused, audio = audio, resume = trigger.pending)
                if (!focused && _notice.value == null) _notice.value = NOTICE_FOCUS_DENIED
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
                        runCatching { surface.showForWake() }.onFailure { log("Painel da wake word falhou", it) }
                    } else {
                        log("Invocação do sistema", null)
                    }
                    listenForCommand(fromBacklog = trigger == Trigger.Invoke, focused = focused, audio = audio) ?: return
                }
            }
            converse(text, speak = focused, audio = audio)
            if (!focused && _notice.value == null) _notice.value = NOTICE_FOCUS_DENIED
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            log("Interação falhou", e)
            warn(e.message ?: e.javaClass.simpleName, tone = focused)
        }
    }

    /**
     * Captura (VAD) e transcreve um comando; `null` se não houve fala ou texto (já avisado).
     *
     * VAD e Whisper só existem durante esta etapa: o Whisper (~2 s para carregar) começa a
     * carregar junto com a captura e é fechado logo depois da transcrição, antes do LLM.
     */
    private suspend fun listenForCommand(fromBacklog: Boolean, focused: Boolean, audio: Channel<FloatArray>): String? =
        coroutineScope {
            var recognizer: SpeechRecognizer? = null
            val loading = async { runCatching { engineLoader.loadRecognizer().also { recognizer = it } } }
            var vad: VoiceActivityDetector? = null
            try {
                vad = engineLoader.loadVad()
                if (focused) cues.onWake()
                _state.value = AssistantState.Capturing()
                val utterance = captureCommand(vad, audio, fromBacklog)
                vad.close()
                vad = null
                closeMic(audio)
                if (utterance == null) {
                    warn(NOTICE_NO_SPEECH, tone = focused)
                    return@coroutineScope null
                }
                _state.value = AssistantState.Transcribing
                val whisper = loading.await().getOrThrow()
                val transcript = whisper.transcribe(utterance, STT_SAMPLE_RATE).trim()
                // Ex.: o servidor falhou e valeu a transcrição do aparelho (sem tom: não é erro).
                whisper.notice?.let { _notice.value = it }
                if (transcript.isEmpty()) {
                    warn(NOTICE_EMPTY_TRANSCRIPT, tone = focused)
                    return@coroutineScope null
                }
                transcript
            } finally {
                vad?.close()
                // Ainda carregando: o loader fecha o que criar depois do cancelamento.
                loading.cancel()
                recognizer?.close()
            }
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

        /** O pedido exige desbloqueio: a frase foi dita e o pedido fica pendente. */
        class Unlock(val reason: String) : SegmentEnd

        /** Ações sensíveis esperando o "sim": a pergunta foi dita; [calls] é a volta inteira. */
        class Confirm(val calls: List<ToolCall>) : SegmentEnd
    }

    /**
     * [speak]: fala a resposta e toca o tom de erro nas falhas (caminho de voz). [audio]: canal
     * do microfone da sessão (confirmação por voz); `null` sem sessão. [resume]: retomada do
     * pedido pendente depois do desbloqueio (ADR 0026).
     */
    private suspend fun converse(
        text: String,
        speak: Boolean,
        audio: Channel<FloatArray>? = null,
        resume: PendingUnlock? = null,
    ) {
        val current = settings()
        addMessage(MessageRole.USER, text)
        if (!current.isConfigured) {
            warn(NOTICE_NOT_CONFIGURED, tone = speak)
            return
        }
        // Pedido novo: o que esperava desbloqueio perde a vez (nunca é retomado depois de outro).
        if (resume == null) clearPending()
        // Lido a cada interação: bloquear no meio de uma conversa já corta o contexto anterior.
        val locked = runCatching { deviceLock.isLocked() }.getOrDefault(true)
        if (resume != null && locked) {
            // Defesa: a retomada só roda desbloqueada (o modo vem do aparelho, não do aviso).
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
            runCatching { agentTools.definitions(turn) }.onFailure { log("Ferramentas indisponíveis", it) }.getOrDefault(emptyList())
        } else {
            emptyList()
        }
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
        val replyId = addMessage(MessageRole.ASSISTANT, "", MessageStatus.STREAMING)
        _state.value = AssistantState.Thinking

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

        fun onRetry(spoken: Channel<String>): (RetryNotice) -> Unit = { retry ->
            // Espera de retry (ADR 0020): avisa na tela só se for perceptível (> 2 s).
            if (retry.delayMs > RETRY_NOTICE_UI_MS) _notice.value = NOTICE_RETRYING
            // Voz: só se a espera for longa (> 4 s).
            if (speak && retry.delayMs > RETRY_NOTICE_SPOKEN_MS) spoken.trySend(SPOKEN_RETRYING)
        }

        suspend fun FlowCollector<String>.line(textLine: String) {
            if (reply.isNotEmpty() && !reply.endsWith("\n")) emit("\n")
            emit(textLine)
        }

        suspend fun FlowCollector<String>.runRound(calls: List<ToolCall>, confirmed: Boolean) {
            val outcomes = coroutineScope { calls.map { call -> async { runTool(call, turn, confirmed) } }.awaitAll() }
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
        fun segment(spoken: Channel<String>, approved: List<ToolCall>?, notConfirmed: Boolean): Flow<String> = flow {
            segmentEnd = SegmentEnd.Done
            if (notConfirmed) {
                line(REPLY_NOT_CONFIRMED)
                return@flow
            }
            if (approved != null) {
                runRound(approved, confirmed = true)
                separate = true
            }
            while (true) {
                val roundText = StringBuilder()
                var calls: List<ToolCall> = emptyList()
                chatClient.streamEvents(llmConfig, transcript.toList(), tools, onRetry(spoken)).collect { event ->
                    when (event) {
                        is ChatEvent.Text -> {
                            if (separate && event.delta.isNotEmpty()) {
                                separate = false
                                if (reply.isNotEmpty()) emit("\n")
                            }
                            roundText.append(event.delta)
                            emit(event.delta)
                        }
                        is ChatEvent.ToolCalls -> calls = event.calls
                    }
                }
                if (calls.isEmpty()) break
                if (toolRounds >= config.maxToolRounds) {
                    log("Limite de ${config.maxToolRounds} voltas de ferramentas atingido", null)
                    line(REPLY_TOOL_LIMIT)
                    break
                }
                toolRounds++
                val assessments = calls.map { call ->
                    runCatching { agentTools.assess(call, turn) }.getOrElse {
                        log("Avaliação da ferramenta falhou: ${call.name.take(80)}", it)
                        ToolAssessment(ToolInfo(call.name, ToolTarget.Unknown, ToolRisk.SENSITIVE), ToolDecision.Deny(ToolMessages.UNKNOWN_TOOL))
                    }
                }
                transcript += ChatMessage(ConversationHistory.ROLE_ASSISTANT, roundText.toString(), toolCalls = calls)
                // Bloqueado e o pedido precisa de mais: nada desta volta executa; vira o pedido pendente.
                val unlock = assessments.firstNotNullOfOrNull { it.decision as? ToolDecision.RequireUnlock }
                if (unlock != null) {
                    log("Pedido exige desbloqueio (${assessments.joinToString { it.info.risk.name }})", null)
                    line(ToolPolicy.unlockPhrase(unlock.reason))
                    segmentEnd = SegmentEnd.Unlock(unlock.reason)
                    break
                }
                // Sensível desbloqueado: pergunta e espera o "sim" antes de executar a volta inteira.
                val confirmations = assessments.mapNotNull { (it.decision as? ToolDecision.RequireConfirmation)?.action }
                if (confirmations.isNotEmpty()) {
                    log("Ação sensível: pedindo confirmação por voz", null)
                    line(ToolPolicy.confirmationQuestion(confirmations))
                    segmentEnd = SegmentEnd.Confirm(calls)
                    break
                }
                if (speak && !waitSpoken && roundText.isBlank()) {
                    waitSpoken = true
                    spoken.trySend(waitPhrase(calls))
                }
                runRound(calls, confirmed = false)
                if (roundText.isNotBlank()) separate = true
            }
        }

        /** Fala (ou só coleta) um trecho; `true` = terminou inteiro, sem erro nem cancelamento. */
        suspend fun play(approved: List<ToolCall>?, notConfirmed: Boolean = false): Boolean {
            var done = false
            _state.value = AssistantState.Thinking
            // Falas fora da resposta (aviso de retry, frase de espera das ferramentas): mesma fila do
            // TTS da resposta, sem fala concorrente; não entram no texto da tela nem no histórico.
            val spoken = Channel<String>(Channel.UNLIMITED)
            val deltas = segment(spoken, approved, notConfirmed)
                .onEach { delta ->
                    if (_notice.value == NOTICE_RETRYING) _notice.value = null
                    reply.append(delta)
                    updateMessage(replyId, reply.toString(), MessageStatus.STREAMING)
                }
                .onCompletion { cause ->
                    spoken.close()
                    if (_notice.value == NOTICE_RETRYING) _notice.value = null
                    when (cause) {
                        null -> {
                            done = true
                            // O texto do turno chegou inteiro (a fala pode seguir): vale para o
                            // contexto mesmo se cancelarem durante a fala. A pergunta de confirmação não.
                            if (segmentEnd !is SegmentEnd.Confirm) completed = true
                        }
                        is CancellationException -> Unit
                        else -> failure = cause
                    }
                }
            if (speak) {
                coroutineScope {
                    val watchers = launch(start = CoroutineStart.UNDISPATCHED) {
                        launch(start = CoroutineStart.UNDISPATCHED) {
                            synthesizer.isSpeaking.first { it }
                            if (_state.value == AssistantState.Thinking) _state.value = AssistantState.Speaking
                        }
                        launch(start = CoroutineStart.UNDISPATCHED) {
                            synthesizer.events.filterIsInstance<TtsEvent.Error>().collect { e ->
                                if (ttsError == null) ttsError = e.message
                            }
                        }
                    }
                    val speech = streamingTts.speak(merge(spoken.receiveAsFlow(), deltas))
                    try {
                        speech.join()
                        // Teto por frase estourou (sintetizador sem onDone): além de
                        // destravar a fala, o controlador avisa que ficou sem voz.
                        if (ttsError == null && failure == null) {
                            (streamingTts.state.value as? StreamingTtsState.Error)?.let { e ->
                                ttsError = e.message
                            }
                        }
                    } finally {
                        if (!speech.isCompleted) streamingTts.stop()
                        watchers.cancel()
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

        var timedOut = false
        var unlockReason: String? = null
        try {
            // B2: teto para LLM travado ou TTS sem onDone (o microfone está fechado). Vale para
            // o turno inteiro, inclusive a janela de confirmação.
            val finished = withTimeoutOrNull(config.replyTimeoutMs) {
                var approved: List<ToolCall>? = null
                while (true) {
                    if (!play(approved)) break
                    when (val end = segmentEnd) {
                        SegmentEnd.Done -> {
                            completed = true
                            break
                        }
                        is SegmentEnd.Unlock -> {
                            unlockReason = end.reason
                            completed = true
                            break
                        }
                        is SegmentEnd.Confirm -> {
                            // A pergunta está inteira na tela: sem "recebendo…" enquanto espera o "sim".
                            updateMessage(replyId, reply.toString(), MessageStatus.DONE)
                            val answer = confirmByVoice(speak, audio)
                            log("Confirmação por voz: $answer", null)
                            if (answer.approved) {
                                approved = end.calls
                            } else {
                                // "Não", silêncio ou ambíguo: nada da volta executa e o turno termina.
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
            // Cancelado: se o texto já tinha chegado inteiro, a troca vale para o contexto.
            if (completed) {
                finishReply(replyId, text, reply.toString(), locked && epoch == lockedEpoch)
            } else {
                endReply(replyId, reply.toString(), MessageStatus.INTERRUPTED)
            }
            throw e
        }

        if (timedOut) {
            log("Resposta passou de ${config.replyTimeoutMs} ms", null)
            if (completed) finishReply(replyId, text, reply.toString(), locked && epoch == lockedEpoch)
            else endReply(replyId, reply.toString(), MessageStatus.INTERRUPTED)
            warn(NOTICE_REPLY_TIMEOUT, tone = speak)
            return
        }
        val error = failure
        when {
            error != null -> {
                endReply(replyId, reply.toString(), MessageStatus.FAILED)
                logLlmFailure(error)
                warn(llmErrorMessage(error), tone = speak)
                // Orçamento do mês esgotado (HTTP 422 budget_exceeded): não passa com o tempo,
                // então o aviso também é falado.
                if (speak && error is LlmException.Http && error.isBudgetExceeded) speakNotice(SPOKEN_BUDGET_EXCEEDED)
            }
            !completed -> endReply(replyId, reply.toString(), MessageStatus.INTERRUPTED)
            reply.isBlank() -> {
                endReply(replyId, "", MessageStatus.DONE)
                warn(NOTICE_EMPTY_REPLY, tone = speak)
            }
            else -> {
                finishReply(replyId, text, reply.toString(), locked && epoch == lockedEpoch)
                unlockReason?.let { reason -> createPending(text, reason, period) }
                if (deniedTools && _notice.value == null) _notice.value = NOTICE_TOOL_DENIED
                ttsError?.let { warn("Sem voz: $it", tone = speak) }
            }
        }
    }

    /**
     * Confirmação por voz (ADR 0026): a pergunta já foi falada; espera a cauda do TTS
     * ([AssistantConfig.reopenMicDelayMs]), reabre o microfone sem wake word e dá
     * [AssistantConfig.confirmWindowMs] para começar a responder. O "sim"/"não" é transcrito pelo
     * Whisper **do aparelho** e lido por [VoiceConfirmation] (só resposta curta reconhecida).
     * Sem foco de áudio na sessão (ligação), microfone indisponível ou falha = [ConfirmationAnswer.SILENCE].
     * Sem sessão (texto digitado no app), abre o microfone só para esta janela.
     */
    private suspend fun confirmByVoice(speak: Boolean, sessionAudio: Channel<FloatArray>?): ConfirmationAnswer {
        if (sessionAudio != null && !speak) return ConfirmationAnswer.SILENCE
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
            ConfirmationAnswer.SILENCE
        }
    }

    /** Executa um pedido de ferramenta com o teto [AssistantConfig.toolTimeoutMs]; nunca lança (exceto cancelamento). */
    private suspend fun runTool(call: ToolCall, turn: AgentTurn, confirmed: Boolean): ToolOutcome = try {
        withTimeoutOrNull(config.toolTimeoutMs) { agentTools.run(call, turn, confirmed) }
            ?: ToolOutcome(ToolMessages.TIMEOUT, isError = true).also {
                log("Ferramenta passou de ${config.toolTimeoutMs} ms: ${call.name.take(80)}", null)
            }
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        log("Ferramenta falhou: ${call.name.take(80)}", e)
        ToolOutcome("Erro ao executar a ferramenta.", isError = true)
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

    private fun finishReply(id: Long, user: String, reply: String, locked: Boolean) {
        updateMessage(id, reply, MessageStatus.DONE)
        history.add(user, reply)
        if (locked) lockedHistory.add(user, reply)
    }

    /** Fecha a resposta com [status]; resposta vazia some da tela. */
    private fun endReply(id: Long, text: String, status: MessageStatus) {
        if (text.isBlank()) {
            _messages.value = _messages.value.filterNot { it.id == id }
        } else {
            updateMessage(id, text, status)
        }
    }

    private fun addMessage(role: MessageRole, text: String, status: MessageStatus = MessageStatus.DONE): Long {
        val id = nextMessageId++
        _messages.value = (_messages.value + ConversationMessage(id, role, text, status)).takeLast(config.maxUiMessages)
        return id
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
        while (audio.tryReceive().isSuccess) Unit // descarta o áudio antigo
        queuedSamples.set(0)
    }

    private fun samplesFor(ms: Long): Long = ms * STT_SAMPLE_RATE / 1000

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

        fun llmErrorMessage(error: Throwable): String = when (error) {
            is LlmException.Http -> "Erro do LLM: ${error.userMessage}"
            is LlmException -> "Erro do LLM: ${error.message ?: error.javaClass.simpleName}"
            else -> "Erro do LLM: ${error.message ?: error.javaClass.simpleName}"
        }
    }
}
