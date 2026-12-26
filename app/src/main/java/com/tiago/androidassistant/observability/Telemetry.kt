package com.tiago.androidassistant.observability

/**
 * Telemetria de produto do Lume (ADR 0029): spans do pipeline de voz, eventos de ciclo de vida e
 * erros tratados, com **vocabulário fechado**. Nenhum método aceita `String` livre: nomes de spans,
 * eventos, atributos e valores são enums com códigos fixos e documentados (docs/sentry.md); os
 * demais valores são números e booleanos. Texto do usuário, transcrição, prompt, resposta,
 * argumentos/resultados de ferramenta, URL/host, nome de modelo, nome de aparelho ou qualquer
 * configuração não têm como entrar por esta API.
 *
 * [None] (DSN vazio, testes) não faz nada. A implementação real ([SentryTelemetry]) nunca lança;
 * quem recebe uma [Telemetry] de fora embrulha em [safe] para que uma falha de telemetria nunca
 * quebre o fluxo.
 */
interface Telemetry {
    /** Abre uma transação (raiz) do pipeline; [op] precisa ser raiz ([SpanOp.root]). */
    fun startTransaction(op: SpanOp): TelemetrySpan

    /** Evento de ciclo de vida: log estruturado (`Sentry.logger()`) e breadcrumb, com limite de taxa. */
    fun event(event: TelemetryEvent, attrs: TelemetryAttrs = TelemetryAttrs.EMPTY)

    /**
     * Exceção **inesperada** tratada (não derruba o app): vira evento de erro com mensagem fixa
     * ([category] + nome da classe), stack trace e sem a mensagem original. Falhas esperadas
     * (rede, HTTP, microfone ocupado) vão por [event].
     */
    fun error(category: ErrorCategory, error: Throwable)

    object None : Telemetry {
        override fun startTransaction(op: SpanOp): TelemetrySpan = TelemetrySpan.None
        override fun event(event: TelemetryEvent, attrs: TelemetryAttrs) = Unit
        override fun error(category: ErrorCategory, error: Throwable) = Unit
    }
}

/** Span aberto. Métodos idempotentes e seguros depois de [finish] (no-op). */
interface TelemetrySpan {
    fun child(op: SpanOp): TelemetrySpan
    fun set(attr: Attr, value: Enum<*>)
    fun set(attr: Attr, value: Long)
    fun set(attr: Attr, value: Boolean)
    fun set(attr: Attr, value: Int) = set(attr, value.toLong())
    fun finish(status: SpanResult)

    object None : TelemetrySpan {
        override fun child(op: SpanOp): TelemetrySpan = this
        override fun set(attr: Attr, value: Enum<*>) = Unit
        override fun set(attr: Attr, value: Long) = Unit
        override fun set(attr: Attr, value: Boolean) = Unit
        override fun finish(status: SpanResult) = Unit
    }
}

/**
 * Roda [block] num span filho [op]. Sem exceção, fecha com [SpanResult.OK] (se o bloco não fechou
 * antes com outro resultado); com exceção, fecha com `cancelled`/`timeout`/`error` em
 * `lume.result` e relança. O fluxo de [block] não muda.
 */
inline fun <T> TelemetrySpan.stage(op: SpanOp, block: (TelemetrySpan) -> T): T {
    val span = child(op)
    try {
        return block(span).also { span.finish(SpanResult.OK) }
    } catch (e: Throwable) {
        val result = spanResultOf(e)
        span.set(Attr.RESULT, result.stageResult)
        span.finish(result)
        throw e
    }
}

/** Resultado de um span que terminou com [e]. */
fun spanResultOf(e: Throwable): SpanResult = when (e) {
    is kotlinx.coroutines.TimeoutCancellationException -> SpanResult.TIMEOUT
    is kotlin.coroutines.cancellation.CancellationException -> SpanResult.CANCELLED
    else -> SpanResult.ERROR
}

val SpanResult.stageResult: StageResult
    get() = when (this) {
        SpanResult.OK -> StageResult.OK
        SpanResult.CANCELLED -> StageResult.CANCELLED
        SpanResult.TIMEOUT -> StageResult.TIMEOUT
        SpanResult.ERROR -> StageResult.ERROR
    }

/** Código fixo de um valor de enum (`ON_DEVICE` → `on_device`). */
val Enum<*>.code: String get() = name.lowercase()

/** Atributos de um evento: só enums, números e booleanos. */
class TelemetryAttrs private constructor(val values: Map<String, Any>) {
    class Builder {
        private val values = LinkedHashMap<String, Any>()
        fun put(attr: Attr, value: Enum<*>) = apply { values[attr.key] = value.code }
        fun put(attr: Attr, value: Long) = apply { values[attr.key] = value }
        fun put(attr: Attr, value: Int) = apply { values[attr.key] = value.toLong() }
        fun put(attr: Attr, value: Boolean) = apply { values[attr.key] = value }
        fun build() = TelemetryAttrs(values.toMap())
    }

    override fun toString(): String = values.toString()

    companion object {
        val EMPTY = TelemetryAttrs(emptyMap())
        inline fun of(block: Builder.() -> Unit): TelemetryAttrs = Builder().apply(block).build()
    }
}

/** Resultado de um span (mapeado para o `status` do Sentry). */
enum class SpanResult { OK, CANCELLED, TIMEOUT, ERROR }

/** Operações (op e descrição do span; nomes fixos documentados em docs/sentry.md). */
enum class SpanOp(val op: String, val root: Boolean = false) {
    /** Um turno de voz/texto, da detecção (ou envio) até o fim da fala. */
    VOICE_TURN("voice.turn", root = true),

    /** Preparo da sessão: garantir/baixar modelos (`ensureModels`). */
    VOICE_PREPARE("voice.prepare", root = true),
    CAPTURE("voice.capture"),
    STT("voice.stt"),

    /** Um pedido ao LLM (uma volta do laço de ferramentas). */
    LLM("voice.llm"),
    TOOL("voice.tool"),
    CONFIRM("voice.confirm"),
    TTS("voice.tts"),
    ;

    companion object {
        /** Ops de transações manuais, amostradas a 100% ([SentrySetup.tracesSampler]). */
        val ROOT_OPS: Set<String> = entries.filter { it.root }.map { it.op }.toSet()
    }
}

/** Chaves de atributo (prefixo `lume.`). Valores: enum (código), número ou booleano. */
enum class Attr(val key: String) {
    TRIGGER("lume.trigger"),
    OUTCOME("lume.outcome"),
    RESULT("lume.result"),
    FOCUS_GRANTED("lume.focus_granted"),
    LOCKED("lume.locked"),
    SPEAK("lume.speak"),
    TOOLS_ENABLED("lume.tools_enabled"),
    TOOLS_OFFERED("lume.tools_offered"),
    TOOL_ROUNDS("lume.tool_rounds"),
    LLM_REQUESTS("lume.llm_requests"),
    RETRY_COUNT("lume.retry_count"),
    FIRST_TOKEN_MS("lume.first_token_ms"),
    TOOL_CALLS("lume.tool_calls"),
    ROUND("lume.round"),
    ERROR_KIND("lume.error_kind"),
    HTTP_STATUS("lume.http_status"),
    HTTP_STATUS_CLASS("lume.http_status_class"),
    BUDGET_EXCEEDED("lume.budget_exceeded"),
    STT_ENGINE("lume.stt_engine"),
    STT_FALLBACK("lume.stt_fallback"),
    AUDIO_MS("lume.audio_ms"),
    SPEECH_DETECTED("lume.speech_detected"),
    TOOL_RISK("lume.tool_risk"),
    TOOL_DECISION("lume.tool_decision"),
    TOOL_TARGET("lume.tool_target"),
    TOOL_CONFIRMED("lume.tool_confirmed"),
    CONFIRM_ANSWER("lume.confirm_answer"),
    FIRST_AUDIO_MS("lume.first_audio_ms"),
    TTS_ERROR("lume.tts_error"),
    PENDING_AGE_MS("lume.pending_age_ms"),
    DOWNLOAD_MODE("lume.download_mode"),
    MODELS_DOWNLOADED("lume.models_downloaded"),
    SESSION_KIND("lume.session_kind"),
    REASON("lume.reason"),
    ATTEMPT("lume.attempt"),
    DELAY_MS("lume.delay_ms"),
    RESTORING("lume.restoring"),
    STAGE("lume.stage"),
    FAILURE_KIND("lume.failure_kind"),
}

/** Nível do log/breadcrumb de um [TelemetryEvent]. */
enum class EventLevel { INFO, WARN, ERROR }

/** Eventos de ciclo de vida (corpo do log = [code]; nunca texto livre). */
enum class TelemetryEvent(val code: String, val level: EventLevel) {
    SESSION_STARTED("session.started", EventLevel.INFO),
    SESSION_FAILED("session.failed", EventLevel.ERROR),
    MODELS_READY("models.ready", EventLevel.INFO),
    MODELS_FAILED("models.failed", EventLevel.ERROR),
    MIC_FAILED("mic.failed", EventLevel.WARN),
    AUDIO_FOCUS_DENIED("audio_focus.denied", EventLevel.WARN),
    SURFACE_FAILED("surface.failed", EventLevel.WARN),
    STT_FALLBACK("stt.fallback", EventLevel.WARN),
    STT_FAILED("stt.failed", EventLevel.ERROR),
    LLM_RETRY("llm.retry", EventLevel.INFO),
    LLM_FAILED("llm.failed", EventLevel.ERROR),
    LLM_TIMEOUT("llm.turn_timeout", EventLevel.WARN),
    TTS_FAILED("tts.failed", EventLevel.WARN),
    TOOL_DENIED("tool.denied", EventLevel.WARN),
    TOOL_FAILED("tool.failed", EventLevel.WARN),
    TOOL_TIMEOUT("tool.timeout", EventLevel.WARN),
    TOOL_LIMIT("tool.round_limit", EventLevel.WARN),
    CONFIRM_ANSWERED("confirm.answered", EventLevel.INFO),
    CONFIRM_FAILED("confirm.failed", EventLevel.WARN),
    UNLOCK_REQUIRED("unlock.required", EventLevel.INFO),
    UNLOCK_RESUMED("unlock.resumed", EventLevel.INFO),
    UNLOCK_EXPIRED("unlock.expired", EventLevel.INFO),
    UNLOCK_DISCARDED("unlock.discarded", EventLevel.INFO),
    UNLOCK_CANCELLED("unlock.cancelled", EventLevel.INFO),
    UNLOCK_NOT_CONFIRMED("unlock.not_confirmed", EventLevel.WARN),
    SERVICE_STARTED("service.started", EventLevel.INFO),
    SERVICE_STOPPED("service.stopped", EventLevel.INFO),
    SERVICE_FOREGROUND_FAILED("service.foreground_failed", EventLevel.WARN),
    SERVICE_RESTORE("service.restore", EventLevel.INFO),
    SERVICE_RETRY("service.retry_scheduled", EventLevel.WARN),
}

/** Categoria de um erro inesperado tratado ([Telemetry.error]); vira tag e fingerprint. */
enum class ErrorCategory(val code: String) {
    SESSION("session_unexpected"),
    INTERACTION("interaction_unexpected"),
    TEXT_TURN("text_turn_unexpected"),
    RESUME("resume_unexpected"),
    STT("stt_unexpected"),
    LLM("llm_unexpected"),
    TTS("tts_unexpected"),
    TOOL_DEFINITIONS("tool_definitions_unexpected"),
    TOOL_ASSESS("tool_assess_unexpected"),
    TOOL_RUN("tool_run_unexpected"),
    CONFIRM("confirm_unexpected"),
    SURFACE("surface_unexpected"),
    SERVICE("service_unexpected"),
}

// ------------------------------------------------------------------ valores de atributo

/** Como o turno começou. */
enum class TurnTrigger { WAKE_WORD, INVOKE, TEXT, UNLOCK_RESUME }

/** Como o turno terminou (`lume.outcome` da transação `voice.turn`). */
enum class TurnOutcome {
    COMPLETED,
    CANCELLED,
    TIMEOUT,
    ERROR,
    LLM_ERROR,
    NOT_CONFIGURED,
    NO_SPEECH,
    EMPTY_TRANSCRIPT,
    EMPTY_REPLY,
    UNLOCK_REQUIRED,
    UNLOCK_NOT_CONFIRMED,
    CONFIRM_DENIED,
}

/** Resultado genérico de uma etapa (`lume.result`). */
enum class StageResult { OK, EMPTY, NO_SPEECH, ERROR, TIMEOUT, CANCELLED, DENIED, BUDGET, DEFERRED }

enum class SttEngine { ON_DEVICE, LITELLM }

/** Tipo da falha do LLM (`lume.error_kind`). */
enum class LlmErrorKind { HTTP, NETWORK, TIMEOUT, PROTOCOL, STREAM, OTHER }

/** Classe do status HTTP (`lume.http_status_class`). */
enum class HttpStatusClass {
    S1XX, S2XX, S3XX, S4XX, S5XX, OTHER;

    companion object {
        fun of(status: Int): HttpStatusClass = when (status) {
            in 100..199 -> S1XX
            in 200..299 -> S2XX
            in 300..399 -> S3XX
            in 400..499 -> S4XX
            in 500..599 -> S5XX
            else -> OTHER
        }
    }
}

/** Risco da ferramenta pedida (espelha `ToolRisk`, mais [UNKNOWN]). */
enum class ToolRiskCode { READ, READ_PRIVATE, WRITE_REVERSIBLE, SENSITIVE, UNKNOWN }

/** Decisão da guarda para a ferramenta. */
enum class ToolDecisionCode { ALLOW, DENY, CONFIRM, UNLOCK }

/** Origem da ferramenta: MCP (Home Assistant), local (busca web, desbloqueio) ou desconhecida. */
enum class ToolTargetCode { MCP, LOCAL, UNKNOWN }

/** Resposta da confirmação por voz (espelha `ConfirmationAnswer`, mais [ERROR]). */
enum class ConfirmAnswerCode { YES, NO, AMBIGUOUS, SILENCE, ERROR }

/** Sessão contínua (escuta) ou de uma interação (invocação). */
enum class SessionKind { CONTINUOUS, ONE_SHOT }

enum class DownloadModeCode { ALLOW_METERED, UNMETERED_ONLY }

/** Motivos fixos de início/parada/restauração do serviço (`lume.reason`). */
enum class ServiceReason {
    START,
    INVOKE,
    RESTORE,
    STOP_BY_USER,
    TASK_REMOVED,
    SESSION_ENDED,
    NO_PERMISSION,
    RESTORE_SKIP,
    RESTORE_WAIT_UNMETERED,
    RESTORE_START,
    DESTROYED,
}

/** Em que fase a sessão falhou (`lume.stage` do `session.failed`). */
enum class SessionStage { PREPARE, LISTEN }

/** Tipo geral de uma falha (`lume.failure_kind`). */
enum class FailureKind { MICROPHONE, LLM, IO, UNEXPECTED }

/** Em que etapa o microfone falhou (`lume.stage`). */
enum class MicStage { OPEN, READ }

/** Embrulha [this] para que nenhuma exceção da telemetria chegue a quem chama. */
fun Telemetry.safe(): Telemetry = if (this === Telemetry.None || this is SafeTelemetry) this else SafeTelemetry(this)

private class SafeTelemetry(private val delegate: Telemetry) : Telemetry {
    override fun startTransaction(op: SpanOp): TelemetrySpan =
        runCatching { SafeSpan(delegate.startTransaction(op)) }.getOrDefault(TelemetrySpan.None)

    override fun event(event: TelemetryEvent, attrs: TelemetryAttrs) {
        runCatching { delegate.event(event, attrs) }
    }

    override fun error(category: ErrorCategory, error: Throwable) {
        runCatching { delegate.error(category, error) }
    }
}

private class SafeSpan(private val delegate: TelemetrySpan) : TelemetrySpan {
    override fun child(op: SpanOp): TelemetrySpan = runCatching { SafeSpan(delegate.child(op)) }.getOrDefault(TelemetrySpan.None)
    override fun set(attr: Attr, value: Enum<*>) {
        runCatching { delegate.set(attr, value) }
    }

    override fun set(attr: Attr, value: Long) {
        runCatching { delegate.set(attr, value) }
    }

    override fun set(attr: Attr, value: Boolean) {
        runCatching { delegate.set(attr, value) }
    }

    override fun finish(status: SpanResult) {
        runCatching { delegate.finish(status) }
    }
}
