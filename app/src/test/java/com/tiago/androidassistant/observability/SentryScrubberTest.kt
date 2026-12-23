package com.tiago.androidassistant.observability

import io.sentry.Breadcrumb
import io.sentry.SentryEvent
import io.sentry.SentryLogEvent
import io.sentry.SentryLogEventAttributeValue
import io.sentry.SentryLogLevel
import io.sentry.protocol.Message
import io.sentry.protocol.Request
import io.sentry.protocol.SentryException
import io.sentry.protocol.SentryId
import io.sentry.protocol.User
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SentryScrubberTest {
    @Test
    fun `URLs, tokens, hosts, IPs and emails are replaced`() {
        val raw = "POST https://litellm.casa.example:4000/v1/chat/completions?key=abc falhou; " +
            "Authorization: Bearer sk-proj-ABCDEF123456; api_key=\"segredo\"; " +
            "Unable to resolve host \"litellm.casa.example\"; Failed to connect to nas.local/192.168.0.10:4000; " +
            "dono: alguem@example.com"
        val out = SentryScrubber.scrub(raw)!!

        for (leak in listOf("litellm.casa.example", "sk-proj", "segredo", "192.168.0.10", "nas.local", "alguem@example.com", "abc")) {
            assertFalse("vazou '$leak' em: $out", out.contains(leak))
        }
        assertTrue(out.contains("[url]"))
        assertTrue(out.contains("Unable to resolve host \"[host]"))
        assertTrue(out.contains("[email]"))
    }

    @Test
    fun `ordinary error text is kept`() {
        val raw = "Index 3 out of bounds for length 2 em com.tiago.androidassistant.core.Foo"
        assertEquals(raw, SentryScrubber.scrub(raw))
    }

    @Test
    fun `long text is truncated`() {
        val out = SentryScrubber.scrub("a".repeat(2_000))!!
        assertEquals(SentryScrubber.MAX_TEXT + 1, out.length)
    }

    @Test
    fun `event keeps only the anonymous user id and drops request and server name`() {
        val event = SentryEvent().apply {
            message = Message().apply {
                formatted = "falhou em https://host.example/x"
                params = listOf("transcrição do usuário")
            }
            exceptions = listOf(SentryException().apply { value = "token=xyz123" })
            request = Request().apply { url = "https://host.example" }
            user = User().apply {
                id = "install-id"
                email = "alguem@example.com"
                ipAddress = "{{auto}}"
                username = "tiago"
                geo = io.sentry.protocol.Geo().apply { city = "Cidade" }
            }
            serverName = "meu-aparelho"
        }

        val out = SentryScrubber.scrubEvent(event)

        assertEquals("falhou em [url]", out.message!!.formatted)
        assertNull(out.message!!.params)
        assertEquals("token=[Filtered]", out.exceptions!!.single().value)
        assertNull(out.request)
        assertNull(out.serverName)
        assertEquals("install-id", out.user!!.id)
        assertNull(out.user!!.email)
        assertNull(out.user!!.ipAddress)
        assertNull(out.user!!.username)
        // Geo vazio explícito: o servidor não infere cidade/região pelo IP da conexão.
        assertNull(out.user!!.geo!!.city)
        assertNull(out.user!!.geo!!.region)
    }

    @Test
    fun `http and console breadcrumbs are dropped, others are scrubbed`() {
        assertNull(SentryScrubber.scrubBreadcrumb(Breadcrumb.http("https://litellm.example/v1", "POST")))
        assertNull(SentryScrubber.scrubBreadcrumb(Breadcrumb().apply { category = "console" }))

        val crumb = Breadcrumb("abriu https://x.example/a").apply {
            category = "ui.lifecycle"
            setData("screen", "MainActivity")
            setData("target", "http://10.0.0.2:4000/v1")
        }
        val out = SentryScrubber.scrubBreadcrumb(crumb)!!
        assertEquals("abriu [url]", out.message)
        assertEquals("MainActivity", out.data["screen"])
        assertEquals("[url]", out.data["target"])
    }

    @Test
    fun `log body and parameters are scrubbed, SDK attributes kept`() {
        val log = SentryLogEvent(SentryId(), 0.0, "chamou https://litellm.example/v1", SentryLogLevel.INFO).apply {
            setAttribute("sentry.release", SentryLogEventAttributeValue("string", "app@0.1.0+1"))
            setAttribute("sentry.message.parameter.0", SentryLogEventAttributeValue("string", "Bearer abc.def.123"))
        }

        val out = SentryScrubber.scrubLog(log)

        assertEquals("chamou [url]", out.body)
        assertEquals("app@0.1.0+1", out.attributes!!["sentry.release"]!!.value)
        assertEquals("Bearer [Filtered]", out.attributes!!["sentry.message.parameter.0"]!!.value)
    }

    @Test
    fun `hosts without scheme and IPv6 are replaced`() {
        val raw = "timeout em litellm.lan:4000, localhost:8765, nas.local, api.exemplo.com.br e " +
            "[fe80::1%wlan0]:4000, 2001:db8::8a2e:370:7334, ::1 e ::ffff:192.168.0.10"
        val out = SentryScrubber.scrub(raw)!!
        for (leak in listOf("litellm.lan", "localhost", "nas.local", "exemplo", "fe80", "2001", "db8", "7334", "::1", "ffff", "192.168")) {
            assertFalse("vazou '$leak' em: $out", out.contains(leak))
        }
    }

    @Test
    fun `class names, file lines, times and common words are kept`() {
        val raw = "java.io.IOException em MainActivity.kt:29 às 14:35:59 (android.net.conn.CONNECTIVITY_CHANGE, " +
            "basic usage, bearer of bad news, com.android.vending)"
        assertEquals(raw, SentryScrubber.scrub(raw))
    }

    @Test
    fun `authorization header value is filtered with its scheme`() {
        assertEquals("Authorization: [Filtered]", SentryScrubber.scrub("Authorization: Bearer abcdefgh"))
        assertEquals("Bearer [Filtered] enviado", SentryScrubber.scrub("Bearer eyJhbGciOi.J9 enviado"))
    }

    @Test
    fun `tags, extras and contexts are scrubbed on events and transactions`() {
        val event = SentryEvent().apply {
            setTag("base_url", "https://litellm.lan:4000/v1")
            setTag("installerStore", "com.android.vending")
            setExtra("detalhe", mapOf("host" to "litellm.lan:4000", "lista" to listOf("token=abc")))
            contexts.put("custom", mapOf("ip" to "10.0.0.2"))
            contexts.setResponse(io.sentry.protocol.Response().apply { headers = mapOf("Authorization" to "x") })
            contexts.setDevice(io.sentry.protocol.Device().apply { name = "Celular do Tiago"; model = "SM-A325M" })
        }

        val out = SentryScrubber.scrubEvent(event)

        assertEquals("[url]", out.getTag("base_url"))
        assertEquals("com.android.vending", out.getTag("installerStore"))
        assertEquals(mapOf("host" to "[host]", "lista" to listOf("token=[Filtered]")), out.getExtra("detalhe"))
        assertEquals(mapOf("ip" to "[ip]"), out.contexts["custom"])
        assertNull(out.contexts.response)
        assertNull(out.contexts.device!!.name)
        assertEquals("SM-A325M", out.contexts.device!!.model)

        val tx = io.sentry.protocol.SentryTransaction(
            "MainActivity", 0.0, 1.0, mutableListOf(), mutableMapOf(), io.sentry.protocol.TransactionInfo("component"),
        ).apply {
            setTag("host", "nas.local")
            setExtra("url", "http://192.168.0.10:4000")
            contexts.put("custom", "ws://litellm.lan/x")
        }
        val outTx = SentryScrubber.scrubTransaction(tx)
        assertEquals("[host]", outTx.getTag("host"))
        assertEquals("[url]", outTx.getExtra("url"))
        assertEquals("[url]", outTx.contexts["custom"])
    }

    @Test
    fun `traces are fully sampled only in debug`() {
        assertEquals(1.0, SentrySetup.tracesSampleRate(debug = true), 0.0)
        assertEquals(0.1, SentrySetup.tracesSampleRate(debug = false), 0.0)
    }
}
