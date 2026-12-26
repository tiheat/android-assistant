package com.tiago.androidassistant.observability

import io.sentry.Breadcrumb
import io.sentry.ISpan
import io.sentry.ITransaction
import io.sentry.Sentry
import io.sentry.SentryAttributes
import io.sentry.SentryLevel
import io.sentry.SentryLogLevel
import io.sentry.SpanStatus
import io.sentry.TransactionContext
import io.sentry.TransactionOptions
import io.sentry.logger.SentryLogParameters
import io.sentry.protocol.TransactionNameSource
import java.util.concurrent.atomic.AtomicBoolean

/**
 * [Telemetry] sobre o SDK do Sentry (ADR 0029). Tudo passa ainda pelo [SentryScrubber] dos
 * callbacks do [SentrySetup]. Nunca lança: cada chamada ao SDK fica num `runCatching`. Sem o SDK
 * ligado (`Sentry.isEnabled()` falso) nada é chamado.
 *
 * Limites (cota do plano Developer, 5k erros/mês):
 * - logs: até [LOG_LIMIT_PER_HOUR] por evento por hora (o breadcrumb local continua);
 * - erros tratados: até [ERROR_LIMIT_PER_HOUR] por categoria por hora e [ERROR_LIMIT_PER_DAY] no total
 *   por dia, por processo.
 */
class SentryTelemetry(
    private val enabled: () -> Boolean = { Sentry.isEnabled() },
    clock: () -> Long = { System.nanoTime() / 1_000_000 },
) : Telemetry {
    private val logLimiter = RateLimiter(clock, LOG_LIMIT_PER_HOUR, HOUR_MS)
    private val errorLimiter = RateLimiter(clock, ERROR_LIMIT_PER_HOUR, HOUR_MS)
    private val dailyErrorLimiter = RateLimiter(clock, ERROR_LIMIT_PER_DAY, DAY_MS)

    override fun startTransaction(op: SpanOp): TelemetrySpan {
        if (!op.root || !enabled()) return TelemetrySpan.None
        return runCatching {
            val options = TransactionOptions().apply {
                // Turnos rodam em corrotinas: não prender o span ao escopo (thread) do Sentry.
                isBindToScope = false
                isWaitForChildren = false
            }
            val tx = Sentry.startTransaction(TransactionContext(op.op, TransactionNameSource.COMPONENT, op.op), options)
            if (tx.isNoOp) TelemetrySpan.None else SentrySpan(tx)
        }.getOrDefault(TelemetrySpan.None)
    }

    override fun event(event: TelemetryEvent, attrs: TelemetryAttrs) {
        if (!enabled()) return
        runCatching {
            Sentry.addBreadcrumb(
                Breadcrumb().apply {
                    category = BREADCRUMB_CATEGORY
                    message = event.code
                    level = event.level.sentryLevel
                    attrs.values.forEach { (k, v) -> setData(k, v) }
                },
            )
        }
        if (!logLimiter.tryAcquire(event.code)) return
        runCatching {
            val params = SentryLogParameters().apply {
                attributes = SentryAttributes.fromMap(attrs.values + (ATTR_EVENT to event.code))
            }
            Sentry.logger().log(event.level.logLevel, params, event.code)
        }
    }

    override fun error(category: ErrorCategory, error: Throwable) {
        if (!enabled()) return
        if (!errorLimiter.tryAcquire(category.code) || !dailyErrorLimiter.tryAcquire(DAILY_KEY)) return
        runCatching {
            val sanitized = sanitize(category, error)
            Sentry.captureException(sanitized) { scope ->
                scope.level = SentryLevel.ERROR
                scope.setTag(TAG_ERROR_CATEGORY, category.code)
                scope.setFingerprint(listOf(FINGERPRINT_PREFIX, category.code, error.javaClass.name))
            }
        }
    }

    private class SentrySpan(private val span: ISpan) : TelemetrySpan {
        private val finished = AtomicBoolean(false)

        override fun child(op: SpanOp): TelemetrySpan {
            if (finished.get() || op.root) return TelemetrySpan.None
            return runCatching { SentrySpan(span.startChild(op.op, op.op)) }.getOrDefault(TelemetrySpan.None)
        }

        override fun set(attr: Attr, value: Enum<*>) = put(attr, value.code)
        override fun set(attr: Attr, value: Long) = put(attr, value)
        override fun set(attr: Attr, value: Boolean) = put(attr, value)

        private fun put(attr: Attr, value: Any) {
            if (finished.get()) return
            runCatching {
                span.setData(attr.key, value)
                // Na raiz, os códigos (enum/booleano) também viram tag: filtro e group by nas telas de Issues.
                if (span is ITransaction && value !is Long && attr in TRANSACTION_TAGS) span.setTag(attr.key, value.toString())
            }
        }

        override fun finish(status: SpanResult) {
            if (!finished.compareAndSet(false, true)) return
            runCatching { span.finish(status.sentryStatus) }
        }
    }

    /** Janela fixa por chave: até [limit] por [windowMs]. */
    internal class RateLimiter(private val clock: () -> Long, private val limit: Int, private val windowMs: Long) {
        private val windows = HashMap<String, Pair<Long, Int>>()

        @Synchronized
        fun tryAcquire(key: String): Boolean {
            val now = clock()
            val (start, count) = windows[key]?.takeIf { now - it.first < windowMs } ?: (now to 0)
            if (count >= limit) {
                windows[key] = start to count
                return false
            }
            windows[key] = start to count + 1
            return true
        }
    }

    companion object {
        const val BREADCRUMB_CATEGORY = "lume"
        const val ATTR_EVENT = "lume.event"
        const val TAG_ERROR_CATEGORY = "lume.error_category"
        const val FINGERPRINT_PREFIX = "lume.handled"
        const val LOG_LIMIT_PER_HOUR = 30
        const val ERROR_LIMIT_PER_HOUR = 5
        const val ERROR_LIMIT_PER_DAY = 50
        private const val HOUR_MS = 3_600_000L
        private const val DAY_MS = 86_400_000L
        private const val DAILY_KEY = "all"
        private const val MAX_CAUSES = 5

        /** Atributos da raiz que também viram tag (códigos de baixa cardinalidade). */
        val TRANSACTION_TAGS = setOf(Attr.TRIGGER, Attr.OUTCOME, Attr.STT_ENGINE, Attr.LOCKED, Attr.FOCUS_GRANTED)

        /**
         * Troca a exceção por uma cópia sem mensagem: [HandledError] com a categoria e o nome da
         * classe original, o mesmo stack trace e as causas reduzidas a [StrippedCause] (só classe e
         * frames). A mensagem original (que pode ter URL, host ou texto) nunca sai.
         */
        internal fun sanitize(category: ErrorCategory, error: Throwable): Throwable {
            var cause: Throwable? = null
            val chain = generateSequence(error.cause) { it.cause }.take(MAX_CAUSES).toList()
            for (original in chain.asReversed()) {
                cause = StrippedCause(original.javaClass.name, cause).also { it.stackTrace = original.stackTrace }
            }
            return HandledError("${category.code}: ${error.javaClass.name}", cause).also { it.stackTrace = error.stackTrace }
        }

        private val EventLevel.sentryLevel: SentryLevel
            get() = when (this) {
                EventLevel.INFO -> SentryLevel.INFO
                EventLevel.WARN -> SentryLevel.WARNING
                EventLevel.ERROR -> SentryLevel.ERROR
            }

        private val EventLevel.logLevel: SentryLogLevel
            get() = when (this) {
                EventLevel.INFO -> SentryLogLevel.INFO
                EventLevel.WARN -> SentryLogLevel.WARN
                EventLevel.ERROR -> SentryLogLevel.ERROR
            }

        private val SpanResult.sentryStatus: SpanStatus
            get() = when (this) {
                SpanResult.OK -> SpanStatus.OK
                SpanResult.CANCELLED -> SpanStatus.CANCELLED
                SpanResult.TIMEOUT -> SpanStatus.DEADLINE_EXCEEDED
                SpanResult.ERROR -> SpanStatus.INTERNAL_ERROR
            }
    }
}

/** Erro tratado enviado ao Sentry: mensagem fixa (categoria + classe original). */
class HandledError(message: String, cause: Throwable?) : Exception(message, cause)

/** Causa reduzida: só o nome da classe original como mensagem. */
class StrippedCause(className: String, cause: Throwable?) : Exception(className, cause)
