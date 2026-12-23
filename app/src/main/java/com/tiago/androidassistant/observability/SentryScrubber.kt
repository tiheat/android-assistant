package com.tiago.androidassistant.observability

import io.sentry.Breadcrumb
import io.sentry.SentryBaseEvent
import io.sentry.SentryEvent
import io.sentry.SentryLogEvent
import io.sentry.SentryLogEventAttributeValue
import io.sentry.protocol.Contexts
import io.sentry.protocol.Geo
import io.sentry.protocol.Response
import io.sentry.protocol.SentryTransaction
import io.sentry.protocol.User

/**
 * Última barreira de privacidade antes de qualquer envio ao Sentry (ADR 0018).
 *
 * O app não manda áudio, transcrição, comando, prompt, histórico nem configurações ao Sentry:
 * nenhum código chama a API do Sentry com esse conteúdo. Ainda assim, mensagens de exceção e
 * breadcrumbs automáticos podem carregar texto do sistema (URL base do LiteLLM, host, token num
 * header copiado para a mensagem). Aqui esse texto é reduzido a marcadores, sem tentar adivinhar
 * o que é seguro.
 */
object SentryScrubber {
    const val FILTERED = "[Filtered]"

    /** Domínios de topo tratados como host (rede local, Tailscale e os públicos mais comuns). */
    private const val HOST_TLDS = "lan|local|localdomain|home|internal|intranet|corp|arpa|ts\\.net|com|net|org|io|br"

    private val replacements: List<Pair<Regex, String>> = listOf(
        // Qualquer URL (http, https, ws, file, content…): some com host, caminho e query.
        Regex("""\b[a-zA-Z][a-zA-Z0-9+.\-]*://\S+""") to "[url]",
        // chave=valor / chave: valor com nomes sensíveis (inclui "Authorization: Bearer xxx").
        Regex(
            """(?i)\b([a-z0-9_\-]*(?:api[_\-]?key|token|secret|password|passwd|authorization|auth|dsn)[a-z0-9_\-]*)""" +
                """(\s*[:=]\s*)(?:(?:bearer|basic)\s+)?("[^"]*"|\S+)""",
        ) to "$1$2$FILTERED",
        // Bearer/Basic soltos: só com cara de credencial (>= 8 caracteres e algum dígito ou símbolo),
        // para não trocar palavras comuns ("basic usage").
        Regex("""(?i)\b(bearer|basic)\s+(?=[A-Za-z0-9._~+/=\-]*[0-9._~+/=\-])[A-Za-z0-9._~+/=\-]{8,}""") to "$1 $FILTERED",
        // Chaves no formato OpenAI/LiteLLM (sk-…, sk-proj-…).
        Regex("""\bsk-[A-Za-z0-9_\-]{6,}""") to FILTERED,
        // Mensagens de rede do OkHttp/Java: "Unable to resolve host "x"", "Failed to connect to x/1.2.3.4:443".
        Regex("""(?i)\b(host\b:?\s*"?)([^\s"]+)""") to "$1[host]",
        Regex("""(?i)\b(connect to\s+)(\S+)""") to "$1[host]",
        // IPv4 com porta opcional (LiteLLM na rede local); antes do IPv6 por causa de ::ffff:1.2.3.4.
        Regex("""\b\d{1,3}(?:\.\d{1,3}){3}(?::\d+)?\b""") to "[ip]",
        // IPv6 (com colchetes, zona e porta opcionais); exige "::" ou um dígito hex a-f para não
        // pegar horários (12:34:56).
        Regex(
            """(?i)(?<![\w:])\[?(?=[0-9a-f:]*(?:::|[a-f]))(?:[0-9a-f]{0,4}:){2,7}[0-9a-f]{0,4}(?:%[\w.]+)?\]?(?::\d{1,5})?(?![\w:])""",
        ) to "[ip]",
        // E-mail.
        Regex("""\b[A-Za-z0-9._%+\-]+@[A-Za-z0-9.\-]+\.[A-Za-z]{2,}\b""") to "[email]",
        // Host com porta sem esquema (litellm.lan:4000, localhost:4000); não pega Arquivo.kt:29.
        Regex(
            """(?i)\b(?:localhost|(?:[a-z0-9\-]+\.)+(?!(?:kt|kts|java|xml)\b)[a-z][a-z0-9\-]*):\d{1,5}\b""",
        ) to "[host]",
        // Host sem porta e sem esquema, terminado num TLD conhecido e fora de nomes de classe
        // (java.io.IOException não casa: o TLD não pode ser seguido de "." ou letra).
        Regex("""(?i)\b(?:[a-z0-9\-]+\.)+(?:$HOST_TLDS)(?![.\w\-])""") to "[host]",
    )

    /** Teto de caracteres de qualquer texto livre enviado (mensagem de exceção, breadcrumb, log). */
    const val MAX_TEXT = 500

    fun scrub(text: String?): String? {
        if (text == null) return null
        var out = text
        for ((regex, replacement) in replacements) out = regex.replace(out!!, replacement)
        return if (out!!.length > MAX_TEXT) out.take(MAX_TEXT) + "…" else out
    }

    /** Categorias de breadcrumb descartadas: requisições HTTP (URL do LiteLLM) e console/logcat. */
    private val droppedBreadcrumbCategories = setOf("http", "console", "Logcat", "logcat")

    fun scrubEvent(event: SentryEvent): SentryEvent {
        event.message?.let { m ->
            m.formatted = scrub(m.formatted)
            m.message = scrub(m.message)
            m.params = null
        }
        event.exceptions?.forEach { it.value = scrub(it.value) }
        scrubBase(event)
        return event
    }

    fun scrubTransaction(transaction: SentryTransaction): SentryTransaction {
        scrubBase(transaction)
        // A descrição do span é imutável: span com texto sensível na descrição sai inteiro.
        transaction.spans.removeAll { span -> scrub(span.description) != span.description }
        transaction.spans.forEach { span ->
            span.data?.let { data ->
                data.keys.toList().forEach { key ->
                    val value = data[key]
                    if (value is String) data[key] = scrub(value)
                }
            }
        }
        return transaction
    }

    /** Campos comuns a eventos e transações: request, usuário, tags, extras e contexts. */
    private fun scrubBase(event: SentryBaseEvent) {
        event.request = null
        event.user = event.user?.let { anonymousUser(it) }
        event.serverName = null
        event.breadcrumbs = event.breadcrumbs?.mapNotNull { scrubBreadcrumb(it) }
        event.tags?.keys?.toList()?.forEach { key -> event.setTag(key, scrub(event.getTag(key)) ?: "") }
        event.extras?.keys?.toList()?.forEach { key -> event.setExtra(key, scrubValue(event.getExtra(key))) }
        scrubContexts(event.contexts)
    }

    /**
     * Contexts tipados do SDK (app, OS, device, runtime, GPU, trace) ficam, menos o nome do
     * aparelho; o context HTTP `response` sai; contexts livres (mapas, listas, texto) são limpos.
     */
    private fun scrubContexts(contexts: Contexts) {
        contexts.remove(Response.TYPE)
        contexts.device?.name = null
        contexts.keys().toList().forEach { key ->
            when (val value = contexts[key]) {
                is String, is Map<*, *>, is Collection<*>, is Array<*> -> contexts.put(key, scrubValue(value) ?: "")
                else -> Unit
            }
        }
    }

    /** Limpa texto em qualquer profundidade de mapas/listas; outros tipos passam como estão. */
    private fun scrubValue(value: Any?): Any? = when (value) {
        is String -> scrub(value)
        is Map<*, *> -> value.entries.associate { (k, v) -> k.toString() to scrubValue(v) }
        is Collection<*> -> value.map { scrubValue(it) }
        is Array<*> -> value.map { scrubValue(it) }
        else -> value
    }

    fun scrubBreadcrumb(breadcrumb: Breadcrumb): Breadcrumb? {
        if (breadcrumb.category in droppedBreadcrumbCategories || breadcrumb.type == "http") return null
        breadcrumb.message = scrub(breadcrumb.message)
        breadcrumb.data.keys.toList().forEach { key ->
            val value = breadcrumb.data[key]
            if (value is String) breadcrumb.setData(key, scrub(value)!!)
        }
        return breadcrumb
    }

    fun scrubLog(log: SentryLogEvent): SentryLogEvent {
        log.body = scrub(log.body) ?: ""
        log.attributes?.let { attributes ->
            attributes.keys.toList().forEach { key ->
                val attribute = attributes[key] ?: return@forEach
                val value = attribute.value
                val sdkAttribute = key.startsWith("sentry.") && !key.startsWith("sentry.message.parameter")
                if (value is String && !sdkAttribute) {
                    attributes[key] = SentryLogEventAttributeValue(attribute.type, scrub(value))
                }
            }
        }
        return log
    }

    /**
     * Só o ID aleatório de instalação do SDK; nada de IP, e-mail, nome ou dados extras. O `geo`
     * vazio explícito impede o servidor de inferir cidade/região pelo IP da conexão.
     */
    private fun anonymousUser(user: User): User? =
        user.id?.let { id -> User().apply { this.id = id; geo = Geo() } }
}
