package com.tiago.androidassistant.core

import com.tiago.androidassistant.audio.stt.STT_SAMPLE_RATE
import com.tiago.androidassistant.audio.tts.SpeechSynthesizer
import com.tiago.androidassistant.audio.tts.StreamingTts
import com.tiago.androidassistant.audio.tts.TtsEvent
import com.tiago.androidassistant.audio.vad.VadEvent
import com.tiago.androidassistant.audio.vad.VoiceActivityDetector
import com.tiago.androidassistant.audio.wake.WakeWordDetection
import com.tiago.androidassistant.audio.wake.WakeWordDetector
import com.tiago.androidassistant.data.AppSettings
import com.tiago.androidassistant.llm.ChatClient
import com.tiago.androidassistant.llm.ChatMessage
import com.tiago.androidassistant.llm.LlmConfig
import com.tiago.androidassistant.llm.LlmException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.filterIsInstance
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.onCompletion
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.launch
import kotlinx.coroutines.selects.select

/**
 * Máquina de estados do assistente de voz (ver [AssistantState]).
 *
 * Uma sessão ([start] → [stop]) carrega os motores ([VoiceEngineLoader]), abre o
 * [Microphone] uma vez e repete:
 *
 * 1. **Listening**: cada bloco de áudio vai para o KWS até a wake word.
 * 2. **Capturing**: o MESMO fluxo de áudio passa a ir para o VAD até `SpeechEnded`
 *    (ou timeout sem fala / teto de captura).
 * 3. Microfone fechado; **Transcribing** com o Whisper; texto vazio volta a escutar.
 * 4. **Thinking**: histórico + pergunta vão ao [ChatClient] em streaming; os deltas
 *    aparecem em [messages] e alimentam o [StreamingTts] frase a frase (**Speaking**).
 * 5. Fim da fala → espera [AssistantConfig.reopenMicDelayMs] → reabre o microfone.
 *
 * Decisões: sem barge-in (microfone fechado enquanto transcreve/pensa/fala, evita
 * eco do alto-falante no KWS/VAD; interrupção só por [cancelTurn]); foco de áudio
 * transitório com ducking da wake word até a volta a escutar; histórico só em
 * memória ([AssistantConfig.maxHistoryExchanges] trocas).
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
    private val wakeCue: WakeCue = WakeCue.None,
    private val config: AssistantConfig = AssistantConfig(),
    private val log: (String, Throwable?) -> Unit = { _, _ -> },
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

    // A fala corre num escopo próprio: a falha do stream do LLM vira estado do
    // StreamingTts (e é tratada aqui), não exceção solta no escopo do app.
    private val ttsScope = CoroutineScope(
        scope.coroutineContext + SupervisorJob(scope.coroutineContext[Job]) +
            CoroutineExceptionHandler { _, e -> log("Fala interrompida por erro", e) },
    )
    private val streamingTts = StreamingTts(synthesizer, ttsScope)

    private val textRequests = Channel<String>(Channel.CONFLATED)

    // Só tocados no dispatcher de [scope].
    private var session: Job? = null
    private var turn: Job? = null
    private var micOpen = false
    private var nextMessageId = 1L

    /**
     * Inicia a sessão de escuta (ou tenta de novo depois de um [AssistantState.Error]).
     * Ignorado se já houver sessão. [onSessionEnd] é chamado quando ESTA sessão
     * termina, por [stop] ou por falha (o serviço usa para se encerrar).
     */
    fun start(onSessionEnd: () -> Unit = {}) {
        scope.launch {
            if (session?.isActive == true) return@launch
            turn?.cancelAndJoin() // interação por texto avulsa
            _notice.value = null
            session = launch {
                try {
                    runSession()
                } finally {
                    onSessionEnd()
                }
            }
        }
    }

    /** Encerra a sessão e solta o microfone. Mantém um [AssistantState.Error] visível. */
    fun stop() {
        scope.launch {
            session?.cancelAndJoin()
            session = null
            turn?.cancelAndJoin()
            if (_state.value !is AssistantState.Error) _state.value = AssistantState.Stopped
        }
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
                    textRequests.trySend(trimmed)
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
            _messages.value = emptyList()
        }
    }

    // ---------------------------------------------------------------- sessão

    private suspend fun runSession() {
        var engines: VoiceEngines? = null
        val audio = Channel<FloatArray>(AUDIO_BUFFER_CHUNKS, BufferOverflow.DROP_OLDEST)
        try {
            _state.value = AssistantState.Preparing(null)
            engines = engineLoader.load { progress -> _state.value = AssistantState.Preparing(progress) }
            while (textRequests.tryReceive().isSuccess) Unit // pedidos velhos
            coroutineScope {
                launch {
                    val message = microphone.failures.first()
                    throw MicrophoneException("Microfone: $message")
                }
                listenLoop(engines, audio)
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            log("Sessão do assistente falhou", e)
            _state.value = AssistantState.Error(e.message ?: e.javaClass.simpleName)
        } finally {
            closeMic(audio)
            audioFocus.release()
            engines?.close()
        }
    }

    private suspend fun CoroutineScope.listenLoop(engines: VoiceEngines, audio: Channel<FloatArray>) {
        while (true) {
            openMic(audio)
            _state.value = AssistantState.Listening
            val trigger = awaitTrigger(engines.wake, audio)
            val job = launch { runInteraction(trigger, engines, audio) }
            turn = job
            job.join()
            turn = null
            closeMic(audio)
            audioFocus.release()
            delay(config.reopenMicDelayMs)
        }
    }

    private sealed interface Trigger {
        class Wake(val detection: WakeWordDetection) : Trigger
        class Text(val text: String) : Trigger
    }

    /** KWS sobre o fluxo do microfone até a wake word (ou um comando por texto). */
    private suspend fun awaitTrigger(wake: WakeWordDetector, audio: Channel<FloatArray>): Trigger {
        wake.reset()
        while (true) {
            val trigger = select<Trigger?> {
                textRequests.onReceive { Trigger.Text(it) }
                audio.onReceive { samples -> wake.accept(samples).firstOrNull()?.let(Trigger::Wake) }
            }
            if (trigger != null) return trigger
        }
    }

    private suspend fun runInteraction(trigger: Trigger, engines: VoiceEngines, audio: Channel<FloatArray>) {
        try {
            _notice.value = null
            audioFocus.acquire(onLost = ::cancelTurn)
            val text = when (trigger) {
                is Trigger.Text -> {
                    closeMic(audio)
                    trigger.text
                }
                is Trigger.Wake -> {
                    log("Wake word: ${trigger.detection.keyword}", null)
                    wakeCue.play()
                    _state.value = AssistantState.Capturing()
                    val utterance = captureCommand(engines.vad, audio)
                    closeMic(audio)
                    if (utterance == null) {
                        _notice.value = NOTICE_NO_SPEECH
                        return
                    }
                    _state.value = AssistantState.Transcribing
                    val transcript = engines.recognizer.transcribe(utterance, STT_SAMPLE_RATE).trim()
                    if (transcript.isEmpty()) {
                        _notice.value = NOTICE_EMPTY_TRANSCRIPT
                        return
                    }
                    transcript
                }
            }
            converse(text, speak = true)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            log("Interação falhou", e)
            _notice.value = e.message ?: e.javaClass.simpleName
        }
    }

    /** VAD sobre o mesmo fluxo de áudio; devolve o comando ou `null` se ninguém falou. */
    private suspend fun captureCommand(vad: VoiceActivityDetector, audio: Channel<FloatArray>): FloatArray? {
        vad.reset()
        val noSpeechLimit = samplesFor(config.noSpeechTimeoutMs)
        val captureLimit = samplesFor(config.maxCaptureMs)
        var heard = 0L
        var started = false
        while (true) {
            val samples = audio.receive()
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

    private suspend fun converse(text: String, speak: Boolean) {
        val current = settings()
        addMessage(MessageRole.USER, text)
        if (!current.isConfigured) {
            _notice.value = NOTICE_NOT_CONFIGURED
            return
        }
        val llmConfig = LlmConfig(
            baseUrl = current.baseUrl,
            model = current.model,
            apiKey = current.apiKey.ifBlank { null },
            systemPrompt = current.systemPrompt.ifBlank { null },
        )
        val request = history.messages() + ChatMessage(ConversationHistory.ROLE_USER, text)
        val replyId = addMessage(MessageRole.ASSISTANT, "", MessageStatus.STREAMING)
        _state.value = AssistantState.Thinking

        val reply = StringBuilder()
        var completed = false
        var failure: Throwable? = null
        val deltas = chatClient.streamChat(llmConfig, request)
            .map { it.delta }
            .onEach { delta ->
                reply.append(delta)
                updateMessage(replyId, reply.toString(), MessageStatus.STREAMING)
            }
            .onCompletion { cause ->
                when (cause) {
                    null -> completed = true
                    is CancellationException -> Unit
                    else -> failure = cause
                }
            }

        var ttsError: String? = null
        try {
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
                    val speech = streamingTts.speak(deltas)
                    try {
                        speech.join()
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
        } catch (e: CancellationException) {
            // Cancelado: se o texto já tinha chegado inteiro, a troca vale para o contexto.
            if (completed) {
                finishReply(replyId, text, reply.toString())
            } else {
                endReply(replyId, reply.toString(), MessageStatus.INTERRUPTED)
            }
            throw e
        }

        val error = failure
        when {
            error != null -> {
                endReply(replyId, reply.toString(), MessageStatus.FAILED)
                _notice.value = llmErrorMessage(error)
            }
            !completed -> endReply(replyId, reply.toString(), MessageStatus.INTERRUPTED)
            reply.isBlank() -> {
                endReply(replyId, "", MessageStatus.DONE)
                _notice.value = NOTICE_EMPTY_REPLY
            }
            else -> {
                finishReply(replyId, text, reply.toString())
                ttsError?.let { _notice.value = "Sem voz: $it" }
            }
        }
    }

    private fun finishReply(id: Long, user: String, reply: String) {
        updateMessage(id, reply, MessageStatus.DONE)
        history.add(user, reply)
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
        microphone.start { samples -> audio.trySend(samples) }
        micOpen = true
    }

    private fun closeMic(audio: Channel<FloatArray>) {
        if (micOpen) {
            microphone.stop()
            micOpen = false
        }
        while (audio.tryReceive().isSuccess) Unit // descarta o áudio antigo
    }

    private fun samplesFor(ms: Long): Long = ms * STT_SAMPLE_RATE / 1000

    companion object {
        /** ~6 s de folga com blocos de 100 ms; além disso descarta o mais antigo. */
        private const val AUDIO_BUFFER_CHUNKS = 64

        const val NOTICE_NO_SPEECH = "Não ouvi nenhum comando depois da palavra de ativação."
        const val NOTICE_EMPTY_TRANSCRIPT = "Não entendi o que foi dito."
        const val NOTICE_NOT_CONFIGURED =
            "Configure a URL base e o modelo em Configurações para o assistente responder."
        const val NOTICE_EMPTY_REPLY = "O servidor não retornou texto."

        fun llmErrorMessage(error: Throwable): String = when (error) {
            is LlmException -> "Erro do LLM: ${error.message}"
            else -> "Erro do LLM: ${error.message ?: error.javaClass.simpleName}"
        }
    }
}
