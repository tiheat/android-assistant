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

/** Uma fala na conversa exibida na UI. */
data class ConversationMessage(
    val id: Long,
    val role: MessageRole,
    val text: String,
    val status: MessageStatus = MessageStatus.DONE,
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
