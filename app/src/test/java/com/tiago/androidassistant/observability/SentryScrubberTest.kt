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
            setAttribute("sentry.message.parameter.0", SentryLogEventAttributeValue("string", "Bearer abc.def"))
        }

        val out = SentryScrubber.scrubLog(log)

        assertEquals("chamou [url]", out.body)
        assertEquals("app@0.1.0+1", out.attributes!!["sentry.release"]!!.value)
        assertEquals("Bearer [Filtered]", out.attributes!!["sentry.message.parameter.0"]!!.value)
    }

    @Test
    fun `traces are fully sampled only in debug`() {
        assertEquals(1.0, SentrySetup.tracesSampleRate(debug = true), 0.0)
        assertEquals(0.1, SentrySetup.tracesSampleRate(debug = false), 0.0)
    }
}
