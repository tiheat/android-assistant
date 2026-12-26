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
import com.tiago.androidassistant.agent.ToolMessages
import com.tiago.androidassistant.agent.ToolOutcome
import com.tiago.androidassistant.agent.ToolRegistry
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

    /** Limpa a conversa da tela e o contexto enviado ao LLM. */
    fun clearConversation() {
        scope.launch {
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
            val trigger = if (invokePending) {
                // Invocação: direto para a captura, sem precisar do KWS.
                requests.tryReceive()
                invokePending = false
                openMic(audio)
                Trigger.Invoke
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
            if (oneShot && !invokePending) return // invocação atendida: solta tudo
            delay(config.reopenMicDelayMs)
        }
    }

    private sealed interface Trigger {
        class Wake(val detection: WakeWordDetection) : Trigger
        class Text(val text: String) : Trigger
        data object Invoke : Trigger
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
            val text = when (trigger) {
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
            converse(text, speak = focused)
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
    ): FloatArray? {
        vad.reset()
        // Invocação: o áudio acumulado durante a carga é processado, mas o prazo vale do bipe.
        // O backlog é só o que está de fato no canal (limitado a AUDIO_BUFFER_CHUNKS blocos).
        val backlog = if (fromBacklog) queuedSamples.get().coerceAtLeast(0) else 0L
        val noSpeechLimit = samplesFor(config.noSpeechTimeoutMs) + backlog
        val captureLimit = samplesFor(config.maxCaptureMs) + backlog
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
                        _state.value = AssistantState.Capturing(speechDetected = true)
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

    /** [speak]: fala a resposta e toca o tom de erro nas falhas (caminho de voz). */
    private suspend fun converse(text: String, speak: Boolean) {
        val current = settings()
        addMessage(MessageRole.USER, text)
        if (!current.isConfigured) {
            warn(NOTICE_NOT_CONFIGURED, tone = speak)
            return
        }
        // Lido a cada interação: bloquear no meio de uma conversa já corta o contexto anterior.
        val locked = runCatching { deviceLock.isLocked() }.getOrDefault(true)
        val context = if (locked) {
            // Outro período de bloqueio (desbloqueou ou apagou a tela desde a última troca
            // bloqueada, mesmo sem interagir): o contexto bloqueado antigo não passa adiante.
            val period = runCatching { deviceLock.lockPeriod() }.getOrNull()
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

        // Ferramentas (ADR 0024): perfil e política pelo estado do aparelho, a cada turno.
        val turn = AgentTurn(
            mode = if (locked) AgentMode.LOCKED else AgentMode.UNLOCKED,
            baseUrl = current.baseUrl,
            profile = AgentProfiles.resolve(current, if (locked) AgentMode.LOCKED else AgentMode.UNLOCKED),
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
        // Falas fora da resposta (aviso de retry, frase de espera das ferramentas): mesma fila do
        // TTS da resposta, sem fala concorrente; não entram no texto da tela nem no histórico.
        val spoken = Channel<String>(Channel.UNLIMITED)
        val onRetry: (RetryNotice) -> Unit = { retry ->
            // Espera de retry (ADR 0020): avisa na tela só se for perceptível (> 2 s).
            if (retry.delayMs > RETRY_NOTICE_UI_MS) _notice.value = NOTICE_RETRYING
            // Voz: só se a espera for longa (> 4 s).
            if (speak && retry.delayMs > RETRY_NOTICE_SPOKEN_MS) spoken.trySend(SPOKEN_RETRYING)
        }
        // Laço de ferramentas: cada volta é um request em streaming; o texto segue para a tela e
        // o TTS como antes; `tool_calls` passam pela guarda e voltam como mensagens `tool`. As
        // mensagens de ferramenta só valem dentro do turno (o histórico guarda só o texto).
        val deltas: Flow<String> = flow {
            val transcript = request.toMutableList()
            var toolRounds = 0
            var waitSpoken = false
            var separate = false
            while (true) {
                val roundText = StringBuilder()
                var calls: List<ToolCall> = emptyList()
                chatClient.streamEvents(llmConfig, transcript.toList(), tools, onRetry).collect { event ->
                    when (event) {
                        is ChatEvent.Text -> {
                            if (separate && event.delta.isNotEmpty()) {
                                separate = false
                                emit("\n")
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
                    if (reply.isNotEmpty()) emit("\n")
                    emit(REPLY_TOOL_LIMIT)
                    break
                }
                toolRounds++
                if (speak && !waitSpoken && roundText.isBlank()) {
                    waitSpoken = true
                    spoken.trySend(waitPhrase(calls))
                }
                transcript += ChatMessage(ConversationHistory.ROLE_ASSISTANT, roundText.toString(), toolCalls = calls)
                val outcomes = coroutineScope { calls.map { call -> async { runTool(call, turn) } }.awaitAll() }
                calls.zip(outcomes).forEach { (call, outcome) ->
                    if (outcome.denied) deniedTools = true
                    transcript += ChatMessage(ChatMessage.ROLE_TOOL, outcome.content, toolCallId = call.id)
                }
                if (roundText.isNotBlank()) separate = true
            }
        }
            .onEach { delta ->
                if (_notice.value == NOTICE_RETRYING) _notice.value = null
                reply.append(delta)
                updateMessage(replyId, reply.toString(), MessageStatus.STREAMING)
            }
            .onCompletion { cause ->
                spoken.close()
                if (_notice.value == NOTICE_RETRYING) _notice.value = null
                when (cause) {
                    null -> completed = true
                    is CancellationException -> Unit
                    else -> failure = cause
                }
            }

        var ttsError: String? = null
        var timedOut = false
        try {
            // B2: teto para LLM travado ou TTS sem onDone (o microfone está fechado).
            val finished = withTimeoutOrNull(config.replyTimeoutMs) {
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
                if (deniedTools && _notice.value == null) {
                    _notice.value = if (locked) NOTICE_TOOL_DENIED_LOCKED else NOTICE_TOOL_DENIED
                }
                ttsError?.let { warn("Sem voz: $it", tone = speak) }
            }
        }
    }

    /** Executa um pedido de ferramenta com o teto [AssistantConfig.toolTimeoutMs]; nunca lança (exceto cancelamento). */
    private suspend fun runTool(call: ToolCall, turn: AgentTurn): ToolOutcome = try {
        withTimeoutOrNull(config.toolTimeoutMs) { agentTools.run(call, turn) }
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
        const val NOTICE_TOOL_DENIED_LOCKED =
            "Com o celular bloqueado o Lume só faz consultas: o pedido de ação foi recusado."
        const val NOTICE_TOOL_DENIED = "O Lume ainda só faz consultas: o pedido de ação foi recusado."

        /** Fim do turno quando o modelo insiste em ferramentas depois de [AssistantConfig.maxToolRounds] voltas. */
        const val REPLY_TOOL_LIMIT = "Não consegui concluir o pedido com as consultas que fiz."
        internal const val SPOKEN_BUDGET_EXCEEDED = "O limite de uso do mês acabou. Ajuste o orçamento no servidor."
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
