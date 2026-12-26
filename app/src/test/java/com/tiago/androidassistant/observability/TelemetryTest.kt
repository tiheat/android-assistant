package com.tiago.androidassistant.observability

import io.sentry.Sentry
import kotlinx.coroutines.CancellationException
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

class TelemetryTest {
    private val codePattern = Regex("^[a-z0-9_.]+$")

    private val valueEnums: List<Array<out Enum<*>>> = listOf(
        TurnTrigger.entries.toTypedArray(),
        TurnOutcome.entries.toTypedArray(),
        StageResult.entries.toTypedArray(),
        SttEngine.entries.toTypedArray(),
        LlmErrorKind.entries.toTypedArray(),
        HttpStatusClass.entries.toTypedArray(),
        ToolRiskCode.entries.toTypedArray(),
        ToolDecisionCode.entries.toTypedArray(),
        ToolTargetCode.entries.toTypedArray(),
        ConfirmAnswerCode.entries.toTypedArray(),
        SessionKind.entries.toTypedArray(),
        DownloadModeCode.entries.toTypedArray(),
        ServiceReason.entries.toTypedArray(),
        MicStage.entries.toTypedArray(),
        SessionStage.entries.toTypedArray(),
        FailureKind.entries.toTypedArray(),
    )

    private fun allCodes(): List<String> =
        SpanOp.entries.map { it.op } + Attr.entries.map { it.key } + TelemetryEvent.entries.map { it.code } +
            ErrorCategory.entries.map { it.code } + valueEnums.flatMap { values -> values.map { it.code } }

    @Test
    fun `vocabulario fechado - codigos em minusculas, unicos por tipo e intactos pelo scrubber`() {
        for (code in allCodes()) {
            assertTrue("código inválido: $code", codePattern.matches(code))
            // Descrição de span alterada pelo scrubber derruba o span inteiro; log/tag viraria marcador.
            assertEquals("scrubber alterou $code", code, SentryScrubber.scrub(code))
        }
        for (codes in listOf(SpanOp.entries.map { it.op }, Attr.entries.map { it.key }, TelemetryEvent.entries.map { it.code })) {
            assertEquals(codes.size, codes.toSet().size)
        }
        assertTrue(Attr.entries.all { it.key.startsWith("lume.") })
        assertEquals(setOf("voice.turn", "voice.prepare"), SpanOp.ROOT_OPS)
        // Mensagem fixa do erro tratado também passa intacta (com nome de classe).
        val message = "${ErrorCategory.TOOL_RUN.code}: java.lang.IllegalStateException"
        assertEquals(message, SentryScrubber.scrub(message))
    }

    @Test
    fun `atributos de evento so guardam codigos, numeros e booleanos`() {
        val attrs = TelemetryAttrs.of {
            put(Attr.TRIGGER, TurnTrigger.WAKE_WORD)
            put(Attr.HTTP_STATUS, 503)
            put(Attr.DELAY_MS, 1_500L)
            put(Attr.BUDGET_EXCEEDED, true)
        }
        assertEquals(
            mapOf("lume.trigger" to "wake_word", "lume.http_status" to 503L, "lume.delay_ms" to 1_500L, "lume.budget_exceeded" to true),
            attrs.values,
        )
        assertTrue(attrs.values.values.all { it is String || it is Long || it is Boolean })
    }

    @Test
    fun `classe de status HTTP`() {
        assertEquals(HttpStatusClass.S4XX, HttpStatusClass.of(429))
        assertEquals(HttpStatusClass.S5XX, HttpStatusClass.of(503))
        assertEquals(HttpStatusClass.S2XX, HttpStatusClass.of(200))
        assertEquals(HttpStatusClass.OTHER, HttpStatusClass.of(0))
    }

    @Test
    fun `None e safe nao fazem nada e nao lancam`() {
        val none = Telemetry.None
        assertSame(none, none.safe())
        assertSame(TelemetrySpan.None, none.startTransaction(SpanOp.VOICE_TURN))
        none.event(TelemetryEvent.SESSION_STARTED)
        none.error(ErrorCategory.SESSION, IllegalStateException())

        val throwing = object : Telemetry {
            override fun startTransaction(op: SpanOp): TelemetrySpan = error("boom")
            override fun event(event: TelemetryEvent, attrs: TelemetryAttrs) = error("boom")
            override fun error(category: ErrorCategory, error: Throwable) = error("boom")
        }.safe()
        assertSame(TelemetrySpan.None, throwing.startTransaction(SpanOp.VOICE_TURN))
        throwing.event(TelemetryEvent.SESSION_STARTED)
        throwing.error(ErrorCategory.SESSION, IllegalStateException())
    }

    @Test
    fun `stage fecha OK, ou cancelled-timeout-error com a excecao relancada`() {
        val t = RecordingTelemetry()
        val root = t.startTransaction(SpanOp.VOICE_TURN) as RecordingTelemetry.Span
        assertEquals(42, root.stage(SpanOp.STT) { 42 })
        assertEquals(SpanResult.OK, root.children.last().status)

        for ((error, expected) in listOf(
            CancellationException("x") to SpanResult.CANCELLED,
            IllegalStateException("x") to SpanResult.ERROR,
        )) {
            try {
                root.stage(SpanOp.LLM) { throw error }
                fail("devia relançar")
            } catch (e: Throwable) {
                assertSame(error, e)
            }
            assertEquals(expected, root.children.last().status)
            assertEquals(expected.stageResult.code, root.children.last()[Attr.RESULT])
        }
    }

    @Test
    fun `SentryTelemetry sem SDK ligado nao chama o Sentry`() {
        assertFalse(Sentry.isEnabled())
        val telemetry = SentryTelemetry()
        assertSame(TelemetrySpan.None, telemetry.startTransaction(SpanOp.VOICE_TURN))
        telemetry.event(TelemetryEvent.SESSION_STARTED)
        telemetry.error(ErrorCategory.SESSION, IllegalStateException())
        assertSame(Telemetry.None, SentrySetup.telemetry())
        // Só raízes abrem transação, mesmo com o SDK "ligado".
        assertSame(TelemetrySpan.None, SentryTelemetry(enabled = { true }).startTransaction(SpanOp.STT))
    }

    @Test
    fun `limitador por chave e janela`() {
        var now = 0L
        val limiter = SentryTelemetry.RateLimiter({ now }, limit = 2, windowMs = 1_000)
        assertTrue(limiter.tryAcquire("a"))
        assertTrue(limiter.tryAcquire("a"))
        assertFalse(limiter.tryAcquire("a"))
        assertTrue(limiter.tryAcquire("b"))
        now = 1_000
        assertTrue(limiter.tryAcquire("a"))
    }

    @Test
    fun `erro tratado sai sem a mensagem original, com stack trace e causas so com a classe`() {
        val root = java.io.IOException("Failed to connect to litellm.lan:4000 com token sk-abcdef123")
        val original = IllegalStateException("transcrição: abre a garagem", root)
        val sanitized = SentryTelemetry.sanitize(ErrorCategory.TOOL_RUN, original)
        assertTrue(sanitized is HandledError)
        assertEquals("tool_run_unexpected: java.lang.IllegalStateException", sanitized.message)
        assertTrue(sanitized.stackTrace.contentEquals(original.stackTrace))
        val cause = sanitized.cause!!
        assertTrue(cause is StrippedCause)
        assertEquals("java.io.IOException", cause.message)
        assertTrue(cause.stackTrace.contentEquals(root.stackTrace))
        assertNull(cause.cause)
        val all = generateSequence(sanitized) { it.cause }.mapNotNull { it.message }.joinToString()
        for (secret in listOf("garagem", "litellm", "sk-", "4000")) assertFalse(all.contains(secret))
    }
}
