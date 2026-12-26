package com.tiago.androidassistant.observability

import io.sentry.Sentry
import io.sentry.SentryEvent
import io.sentry.SentryLogEvent
import io.sentry.SentryOptions
import io.sentry.SpanStatus
import io.sentry.protocol.SentryTransaction
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.util.Collections

/**
 * [SentryTelemetry] com o SDK de verdade na JVM, DSN falso e os callbacks do [SentryScrubber]:
 * nada sai pela rede (os callbacks guardam e descartam), e o teste vê o que seria enviado.
 */
class SentryTelemetryTest {
    private val transactions = Collections.synchronizedList(mutableListOf<SentryTransaction>())
    private val events = Collections.synchronizedList(mutableListOf<SentryEvent>())
    private val logs = Collections.synchronizedList(mutableListOf<SentryLogEvent>())

    @Before
    fun setUp() {
        Sentry.init { options: SentryOptions ->
            options.dsn = "https://key@o0.ingest.sentry.io/0"
            options.release = "test@1"
            // Release: automáticas a 0.1; voz sempre (o teste prova que o sampler ignora a taxa).
            options.tracesSampleRate = 0.0
            options.tracesSampler = SentrySetup.tracesSampler(debug = false)
            options.logs.isEnabled = true
            options.logs.setBeforeSend { log ->
                logs += SentryScrubber.scrubLog(log)
                null
            }
            options.beforeSend = SentryOptions.BeforeSendCallback { event, _ ->
                events += SentryScrubber.scrubEvent(event)
                null
            }
            options.beforeSendTransaction = SentryOptions.BeforeSendTransactionCallback { tx, _ ->
                transactions += SentryScrubber.scrubTransaction(tx)
                null
            }
        }
    }

    @After
    fun tearDown() {
        Sentry.close()
    }

    @Test
    fun `voice_turn sai inteiro a 100 por cento com filhos, atributos e tags`() {
        val telemetry = SentryTelemetry()
        val turn = telemetry.startTransaction(SpanOp.VOICE_TURN)
        turn.set(Attr.TRIGGER, TurnTrigger.WAKE_WORD)
        turn.set(Attr.LOCKED, false)
        val stt = turn.child(SpanOp.STT)
        stt.set(Attr.STT_ENGINE, SttEngine.LITELLM)
        stt.set(Attr.AUDIO_MS, 1_200L)
        stt.finish(SpanResult.OK)
        val llm = turn.child(SpanOp.LLM)
        llm.set(Attr.HTTP_STATUS_CLASS, HttpStatusClass.S5XX)
        llm.finish(SpanResult.ERROR)
        turn.set(Attr.OUTCOME, TurnOutcome.LLM_ERROR)
        turn.finish(SpanResult.ERROR)
        turn.finish(SpanResult.OK) // idempotente
        Sentry.flush(2_000)

        val tx = transactions.single()
        assertEquals("voice.turn", tx.transaction)
        assertEquals("wake_word", tx.getTag("lume.trigger"))
        assertEquals("llm_error", tx.getTag("lume.outcome"))
        assertEquals(SpanStatus.INTERNAL_ERROR, tx.contexts.trace!!.status)
        assertEquals(listOf("voice.stt", "voice.llm"), tx.spans.map { it.op })
        val sttSpan = tx.spans.first { it.op == "voice.stt" }
        assertEquals("voice.stt", sttSpan.description)
        assertEquals("litellm", sttSpan.data!!["lume.stt_engine"])
        assertEquals(1_200L, (sttSpan.data!!["lume.audio_ms"] as Number).toLong())
        assertEquals(SpanStatus.INTERNAL_ERROR, tx.spans.first { it.op == "voice.llm" }.status)
    }

    @Test
    fun `evento vira log estruturado com corpo e atributos fixos`() {
        val telemetry = SentryTelemetry()
        telemetry.event(
            TelemetryEvent.LLM_FAILED,
            TelemetryAttrs.of {
                put(Attr.ERROR_KIND, LlmErrorKind.HTTP)
                put(Attr.HTTP_STATUS, 503)
            },
        )
        Sentry.flush(2_000)
        val log = logs.single()
        assertEquals("llm.failed", log.body)
        assertEquals("llm.failed", log.attributes!!["lume.event"]!!.value)
        assertEquals("http", log.attributes!!["lume.error_kind"]!!.value)
        assertEquals(503L, (log.attributes!!["lume.http_status"]!!.value as Number).toLong())
    }

    @Test
    fun `logs acima do limite por hora nao saem`() {
        val telemetry = SentryTelemetry()
        repeat(SentryTelemetry.LOG_LIMIT_PER_HOUR + 10) { telemetry.event(TelemetryEvent.LLM_RETRY) }
        Sentry.flush(2_000)
        assertEquals(SentryTelemetry.LOG_LIMIT_PER_HOUR, logs.size)
    }

    @Test
    fun `erro tratado sai com mensagem fixa, tag, fingerprint e sem dados`() {
        val telemetry = SentryTelemetry()
        telemetry.error(
            ErrorCategory.TOOL_RUN,
            IllegalStateException("abre a garagem em http://litellm.lan:4000", java.io.IOException("Bearer sk-abcdef123456")),
        )
        Sentry.flush(2_000)
        val event = events.single()
        assertEquals("tool_run_unexpected", event.getTag(SentryTelemetry.TAG_ERROR_CATEGORY))
        assertEquals(listOf("lume.handled", "tool_run_unexpected", "java.lang.IllegalStateException"), event.fingerprints)
        val values = event.exceptions!!.mapNotNull { it.value }
        assertTrue(values.contains("tool_run_unexpected: java.lang.IllegalStateException"))
        val all = values.joinToString()
        for (secret in listOf("garagem", "litellm", "sk-", "Bearer")) assertFalse("$secret vazou: $all", all.contains(secret))
        assertNotNull(event.exceptions!!.first().stacktrace)
    }

    @Test
    fun `erros tratados respeitam o teto por categoria`() {
        val telemetry = SentryTelemetry()
        repeat(SentryTelemetry.ERROR_LIMIT_PER_HOUR + 3) { telemetry.error(ErrorCategory.STT, IllegalStateException()) }
        telemetry.error(ErrorCategory.TTS, IllegalStateException())
        Sentry.flush(2_000)
        assertEquals(SentryTelemetry.ERROR_LIMIT_PER_HOUR + 1, events.size)
    }
}
