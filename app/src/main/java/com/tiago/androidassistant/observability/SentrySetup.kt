package com.tiago.androidassistant.observability

import android.content.Context
import com.tiago.androidassistant.BuildConfig
import io.sentry.KeyValueCollectionBehavior
import io.sentry.SentryOptions
import io.sentry.android.core.SentryAndroid
import io.sentry.android.core.SentryAndroidOptions

/**
 * Inicialização manual do Sentry (ADR 0018), chamada no `Application.onCreate`.
 *
 * - DSN vem do build (`SENTRY_DSN` no ambiente ou `sentry.dsn` no `local.properties`); vazio, o SDK
 *   não sobe (CI de PR, forks, testes).
 * - Erros, crashes JVM/nativos e ANR ficam ligados; tracing com 100% em debug e 10% em release;
 *   logs só pela API `Sentry.logger()` (sem Logcat/Timber).
 * - Session Replay, screenshot e view hierarchy desligados: a tela mostra transcrições e respostas.
 * - Data Collection toda desligada (usuário/IP, headers, cookies, corpos, query, caminhos) e
 *   [SentryScrubber] em todo envio.
 */
object SentrySetup {
    /** Taxa de tracing por build: 1.0 em debug (verificação local), 0.1 em release. */
    fun tracesSampleRate(debug: Boolean): Double = if (debug) 1.0 else 0.1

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
