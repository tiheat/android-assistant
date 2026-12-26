package com.tiago.androidassistant.core

/**
 * Fase do loop de voz do [AssistantController].
 *
 * Ciclo normal: [Stopped] → [Preparing] → [Listening] → (wake word) [Capturing] →
 * [Transcribing] → [Thinking] → [Speaking] → [Listening]. Falhas de uma interação
 * (texto vazio, LLM, TTS) voltam a [Listening] e aparecem em
 * [AssistantController.notice]; falhas da sessão (modelo, microfone) param em [Error].
 */
sealed interface AssistantState {
    /** Microfone fechado, sem sessão. */
    data object Stopped : AssistantState

    /**
     * Baixando ([progress] em 0..1) ou carregando (`null`) os modelos de wake word,
     * VAD e STT.
     */
    data class Preparing(val progress: Float?) : AssistantState

    /** Microfone aberto, KWS esperando "Hey Jarvis". */
    data object Listening : AssistantState

    /** Wake word ouvida: o VAD está segmentando o comando. [speechDetected] = já há fala. */
    data class Capturing(val speechDetected: Boolean = false) : AssistantState

    /** Microfone solto; Whisper transcrevendo o comando. */
    data object Transcribing : AssistantState

    /** Esperando/recebendo a resposta do LLM (ainda sem fala). */
    data object Thinking : AssistantState

    /** TTS falando a resposta (o LLM pode ainda estar transmitindo). */
    data object Speaking : AssistantState

    /**
     * Pergunta de confirmação de uma ação sensível já falada: microfone reaberto (sem wake word)
     * por [AssistantConfig.confirmWindowMs] esperando "sim" ou "não" (ADR 0026).
     */
    data class Confirming(val speechDetected: Boolean = false) : AssistantState

    /** A sessão parou por uma falha; [AssistantController.start] tenta de novo. */
    data class Error(val message: String) : AssistantState
}

/** `true` nas fases de uma interação em curso, que [AssistantController.cancelTurn] interrompe. */
val AssistantState.isTurnActive: Boolean
    get() = this is AssistantState.Capturing || this == AssistantState.Transcribing ||
        this == AssistantState.Thinking || this == AssistantState.Speaking || this is AssistantState.Confirming

/** `true` enquanto há sessão de escuta (do preparo até parar). */
val AssistantState.isSessionActive: Boolean
    get() = this != AssistantState.Stopped && this !is AssistantState.Error

enum class MessageRole { USER, ASSISTANT }

enum class MessageStatus {
    /** Resposta ainda chegando do LLM. */
    STREAMING,
    DONE,

    /** Cancelada pelo usuário no meio. */
    INTERRUPTED,

    /** O LLM falhou no meio da resposta. */
    FAILED,
}

/**
 * Tipo de item da conversa na tela (issue #80, ADR 0030). Só [USER] e [REPLY] formam a troca que
 * vai para o histórico do LLM; [INTERIM] e [ACTIONS] existem só na tela/sessão.
 */
enum class MessageKind {
    /** Pedido do usuário (voz transcrita ou texto). */
    USER,

    /** Resposta final do assistente no turno (ou a frase que fecha o turno). */
    REPLY,

    /**
     * Fala intermediária do assistente: frase de espera ("Um momento, vou verificar."), "Tentando
     * de novo…", texto do modelo antes de chamar ferramentas, pergunta de confirmação e avisos
     * falados. Aparece em caixa própria, nunca concatenada na resposta final.
     */
    INTERIM,

    /** Cartão das ações (ferramentas) de uma volta do modo agêntico; ver [ConversationMessage.actions]. */
    ACTIONS,
    ;

    companion object {
        fun of(role: MessageRole): MessageKind = if (role == MessageRole.USER) USER else REPLY
    }
}

/** Desfecho/estado de uma ação do modo agêntico, como aparece no cartão. */
enum class ToolActivityState {
    RUNNING,
    DONE,
    AWAITING_CONFIRMATION,
    AWAITING_UNLOCK,

    /** O usuário desbloqueou: o pedido segue num turno novo (o modelo replaneja do zero). */
    UNLOCKED,

    /** A guarda do app recusou (não executou). */
    DENIED,

    /** O usuário disse "não", ficou em silêncio na confirmação ou cancelou o desbloqueio. */
    DECLINED,
    FAILED,
    TIMED_OUT,

    /** Turno cancelado/encerrado (ou pedido descartado) antes do desfecho. */
    INTERRUPTED,
    ;

    /** Ainda sem desfecho: cancelar o turno fecha como [INTERRUPTED]. */
    val isOpen: Boolean get() = this == RUNNING || this == AWAITING_CONFIRMATION || this == AWAITING_UNLOCK
}

/**
 * Uma ação no cartão: [label] é a descrição em linguagem natural da [com.tiago.androidassistant.agent.ToolPolicy]
 * (ex.: "Ligar luz em sala"), nunca o JSON, os argumentos crus nem o resultado da ferramenta.
 */
data class ToolActivity(val label: String, val state: ToolActivityState)

/** Um item da conversa exibida na UI (bolha, fala intermediária ou cartão de ações). */
data class ConversationMessage(
    val id: Long,
    val role: MessageRole,
    val text: String,
    val status: MessageStatus = MessageStatus.DONE,
    val kind: MessageKind = MessageKind.of(role),
    /** Só em [MessageKind.ACTIONS]: as chamadas da mesma volta, na ordem pedida pelo modelo. */
    val actions: List<ToolActivity> = emptyList(),
)

/** Parâmetros do loop de voz. Tempos de captura contados em amostras de áudio (16 kHz). */
data class AssistantConfig(
    /** Trocas (usuário + assistente) enviadas ao LLM como contexto. */
    val maxHistoryExchanges: Int = 10,
    /** Mensagens mantidas na tela. */
    val maxUiMessages: Int = 100,
    /** Depois da wake word, desiste se não começar fala neste tempo. */
    val noSpeechTimeoutMs: Long = 6_000,
    /** Teto do comando: fecha o que tiver (o VAD já corta em 20 s de fala contínua). */
    val maxCaptureMs: Long = 25_000,
    /** Teto de Thinking + Speaking (LLM travado, TTS sem fim): volta a escutar com aviso. */
    val replyTimeoutMs: Long = 120_000,
    /** Renovação do wake lock da sessão (o lock Android tem teto de segurança de 10 min). */
    val wakeLockRefreshMs: Long = 5 * 60_000,
    /** Espera depois do fim do TTS antes de reabrir o microfone (cauda do alto-falante). */
    val reopenMicDelayMs: Long = 300,
    /**
     * Voltas de ferramentas por turno (ADR 0024): depois disso, um novo pedido de ferramenta
     * encerra o turno com aviso. O teto total continua sendo [replyTimeoutMs].
     */
    val maxToolRounds: Int = 4,
    /** Teto de cada execução de ferramenta: estourou, volta ao modelo como erro de tempo. */
    val toolTimeoutMs: Long = 8_000,
    /** Confirmação por voz: janela para começar a responder, depois da cauda do TTS (ADR 0026). */
    val confirmWindowMs: Long = 5_000,
    /** Teto da resposta de confirmação depois que a fala começou (resposta curta). */
    val confirmMaxAnswerMs: Long = 3_000,
    /** Validade do pedido que espera o desbloqueio (Fase 3). */
    val pendingUnlockTtlMs: Long = 2 * 60_000,
    /** Depois do aviso de desbloqueio, quanto esperar o aparelho constar desbloqueado. */
    val unlockSettleMs: Long = 2_000,
)
