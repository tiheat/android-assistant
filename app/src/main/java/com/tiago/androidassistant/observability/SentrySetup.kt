package com.tiago.androidassistant.observability

import android.content.Context
import com.tiago.androidassistant.BuildConfig
import io.sentry.KeyValueCollectionBehavior
import io.sentry.SamplingContext
import io.sentry.Sentry
import io.sentry.SentryOptions
import io.sentry.android.core.SentryAndroid
import io.sentry.android.core.SentryAndroidOptions

/**
 * Inicialização manual do Sentry (ADR 0018), chamada no `Application.onCreate`.
 *
 * - DSN vem do build (`SENTRY_DSN` no ambiente ou `sentry.dsn` no `local.properties`); vazio, o SDK
 *   não sobe (CI de PR, forks, testes).
 * - Erros, crashes JVM/nativos e ANR ficam ligados; tracing: transações manuais do pipeline de voz
 *   ([SpanOp.ROOT_OPS]) sempre a 100%, automáticas (app start, Activities) a 100% em debug e 10% em
 *   release ([tracesSampler], ADR 0029); logs só pela API `Sentry.logger()` (sem Logcat/Timber).
 * - Release Health: sessões automáticas (foreground do app) ligadas explicitamente.
 * - Session Replay, screenshot e view hierarchy desligados: a tela mostra transcrições e respostas.
 * - Data Collection toda desligada (usuário/IP, headers, cookies, corpos, query, caminhos) e
 *   [SentryScrubber] em todo envio.
 */
object SentrySetup {
    /** Taxa de tracing das transações automáticas: 1.0 em debug (verificação local), 0.1 em release. */
    fun tracesSampleRate(debug: Boolean): Double = if (debug) 1.0 else 0.1

    /** Transações manuais do pipeline de voz (`voice.turn`, `voice.prepare`): todas. */
    const val VOICE_SAMPLE_RATE = 1.0

    /**
     * Amostragem por transação: as do pipeline de voz (op em [SpanOp.ROOT_OPS]) a
     * [VOICE_SAMPLE_RATE]; filhas seguem a decisão do pai; o resto (automáticas) a
     * [tracesSampleRate]. Volume esperado: dezenas de turnos/dia × ~6 spans, longe dos 5M/mês.
     */
    fun tracesSampler(debug: Boolean): SentryOptions.TracesSamplerCallback =
        SentryOptions.TracesSamplerCallback { context -> sampleRate(context, debug) }

    internal fun sampleRate(context: SamplingContext, debug: Boolean): Double {
        val tx = context.transactionContext
        if (tx.operation in SpanOp.ROOT_OPS) return VOICE_SAMPLE_RATE
        tx.parentSampled?.let { return if (it) 1.0 else 0.0 }
        return tracesSampleRate(debug)
    }

    /** Telemetria do processo: [SentryTelemetry] com o SDK ligado (DSN), senão [Telemetry.None]. */
    fun telemetry(): Telemetry = if (Sentry.isEnabled()) SentryTelemetry() else Telemetry.None

    fun release(): String = "${BuildConfig.APPLICATION_ID}@${BuildConfig.VERSION_NAME}+${BuildConfig.VERSION_CODE}"

    fun init(context: Context) {
        val dsn = BuildConfig.SENTRY_DSN
        if (dsn.isBlank()) return
        SentryAndroid.init(context) { options -> configure(options, dsn) }
    }

    internal fun configure(options: SentryAndroidOptions, dsn: String) {
        options.dsn = dsn
        options.environment = BuildConfig.SENTRY_ENVIRONMENT
        options.release = release()
        options.isDebug = false

        options.sampleRate = 1.0
        options.tracesSampleRate = tracesSampleRate(BuildConfig.DEBUG)
        // O sampler tem precedência sobre a taxa: voz a 100%, automáticas na taxa acima.
        options.tracesSampler = tracesSampler(BuildConfig.DEBUG)
        // Release Health (crash-free sessions/users): padrão do SDK, fixado para não sumir num upgrade.
        // A sessão segue o foreground do processo (ProcessLifecycleOwner); a escuta em segundo
        // plano não abre sessão (ADR 0029).
        options.isEnableAutoSessionTracking = true
        // Sem OkHttp instrumentado; e, se um dia houver, nada de headers de trace para o LiteLLM.
        options.setTracePropagationTargets(emptyList())

        options.logs.isEnabled = true
        options.logs.setBeforeSend { log -> SentryScrubber.scrubLog(log) }

        // Privacidade: nada de PII nem coleta automática de dados de rede/arquivos.
        @Suppress("DEPRECATION")
        options.isSendDefaultPii = false
        options.dataCollection.userInfo = false
        options.dataCollection.cookies = KeyValueCollectionBehavior.off()
        options.dataCollection.httpHeaders.request = KeyValueCollectionBehavior.off()
        options.dataCollection.httpHeaders.response = KeyValueCollectionBehavior.off()
        options.dataCollection.urlQueryParams = KeyValueCollectionBehavior.off()
        options.dataCollection.httpBodies = emptySet()
        options.dataCollection.graphql.document = false
        options.dataCollection.graphql.variables = false
        options.dataCollection.filePaths = false

        // A tela tem transcrição, resposta e configurações: nada de imagem ou árvore de views.
        options.isAttachScreenshot = false
        options.isAttachViewHierarchy = false
        options.sessionReplay.sessionSampleRate = 0.0
        options.sessionReplay.onErrorSampleRate = 0.0

        options.addInAppInclude("com.tiago.androidassistant")

        options.beforeSend = SentryOptions.BeforeSendCallback { event, _ -> SentryScrubber.scrubEvent(event) }
        options.beforeSendTransaction =
            SentryOptions.BeforeSendTransactionCallback { tx, _ -> SentryScrubber.scrubTransaction(tx) }
        options.beforeBreadcrumb =
            SentryOptions.BeforeBreadcrumbCallback { crumb, _ -> SentryScrubber.scrubBreadcrumb(crumb) }
    }
}
