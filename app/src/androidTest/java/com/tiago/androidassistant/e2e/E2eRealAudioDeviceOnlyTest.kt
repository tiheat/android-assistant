package com.tiago.androidassistant.e2e

import android.os.SystemClock
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.tiago.androidassistant.TestHooks
import com.tiago.androidassistant.audio.targetContext
import com.tiago.androidassistant.core.AssistantState
import com.tiago.androidassistant.core.MessageRole
import com.tiago.androidassistant.core.MessageStatus
import com.tiago.androidassistant.AppContainer
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Áudio **real** no aparelho físico (Galaxy A32): microfone e TTS do sistema de verdade, LLM no
 * [FakeLlmServer] (nenhum segredo nem LLM real). Precisa de uma pessoa falando perto do aparelho.
 * Só com `-e deviceOnly true` (`mise run e2e-device`); o roteiro está em
 * `docs/e2e-roteiro-device.md` (D-01/D-02).
 */
@DeviceOnly
@RunWith(AndroidJUnit4::class)
class E2eRealAudioDeviceOnlyTest {

    @get:Rule
    val artifacts = FailureArtifactsRule()

    private var llm: FakeLlmServer? = null

    @Before
    fun setUp() {
        assumeTrue("só com -e deviceOnly true (aparelho físico)", instrumentationArgs.getString("deviceOnly") == "true")
        grantRuntimePermissions()
        wakeAndUnlock()
    }

    @After
    fun tearDown() {
        runCatching { AppContainer.get(targetContext).assistantController.stop() }
        TestHooks.reset()
        llm?.close()
    }

    private val waitSeconds: Long get() = instrumentationArgs.getString("speakWithinSeconds")?.toLongOrNull() ?: 60

    /**
     * D-01: diga "Hey Jarvis" e, depois do bipe, "que horas são?". Passa quando o comando falado
     * chega ao LLM fake e a resposta é falada pelo TTS real até voltar a escutar. Registra latência
     * por etapa e PSS (E2E_METRIC).
     */
    @Test
    fun d01_vozRealHeyJarvisComandoEResposta() {
        val server = FakeLlmServer().also { llm = it }
        server.enqueueSse("Teste do assistente concluído. ", "A voz funcionou.")
        TestHooks.install { settings = { server.settings() } }
        val controller = AppContainer.get(targetContext).assistantController
        val t0 = SystemClock.elapsedRealtime()
        controller.start()
        runBlocking { withTimeout(180_000) { controller.state.first { it == AssistantState.Listening } } }
        E2eMetrics.check("listening_ready_ms", SystemClock.elapsedRealtime() - t0, "ms", "D-01")
        E2eMetrics.check("pss_listening_kb", E2eMetrics.pssKb(), "KB", "D-01")
        e2eLog(">>> FALE AGORA: \"Hey Jarvis\" … (bipe) … \"que horas são?\" (até $waitSeconds s)")

        val capturing = runBlocking { withTimeout(waitSeconds * 1000) { controller.state.first { it is AssistantState.Capturing } } }
        val tCapture = SystemClock.elapsedRealtime()
        e2eLog("wake word detectada: $capturing")
        runBlocking { withTimeout(60_000) { controller.state.first { it == AssistantState.Thinking } } }
        val tThinking = SystemClock.elapsedRealtime()
        runBlocking { withTimeout(60_000) { controller.state.first { it == AssistantState.Speaking } } }
        val tSpeaking = SystemClock.elapsedRealtime()
        runBlocking { withTimeout(60_000) { controller.state.first { it == AssistantState.Listening } } }
        val tBack = SystemClock.elapsedRealtime()

        val messages = controller.messages.value
        e2eLog("D-01: conversa=$messages aviso=${controller.notice.value}")
        assertEquals(1, server.requestCount)
        assertTrue(messages.first { it.role == MessageRole.USER }.text.isNotBlank())
        assertEquals(MessageStatus.DONE, messages.last().status)
        E2eMetrics.check("capture_ms", tThinking - tCapture, "ms", "D-01 (captura+STT)")
        E2eMetrics.check("think_to_speech_ms", tSpeaking - tThinking, "ms", "D-01")
        E2eMetrics.check("speech_to_listening_ms", tBack - tSpeaking, "ms", "D-01")
        E2eMetrics.check("pss_after_turn_kb", E2eMetrics.pssKb(), "KB", "D-01")
    }

    /**
     * D-02: falso positivo com áudio real — fique em silêncio/conversa normal SEM dizer a wake word
     * pelo tempo pedido (`-e quietSeconds 120`, padrão 60). Passa se nenhuma captura abrir.
     */
    @Test
    fun d02_semWakeWordNaoDisparaComAudioReal() {
        val server = FakeLlmServer().also { llm = it }
        TestHooks.install { settings = { server.settings() } }
        val controller = AppContainer.get(targetContext).assistantController
        controller.start()
        runBlocking { withTimeout(180_000) { controller.state.first { it == AssistantState.Listening } } }
        val quiet = instrumentationArgs.getString("quietSeconds")?.toLongOrNull() ?: 60
        e2eLog(">>> NÃO diga a wake word pelos próximos $quiet s (pode conversar/ter TV ligada)")
        val end = SystemClock.elapsedRealtime() + quiet * 1000
        while (SystemClock.elapsedRealtime() < end) {
            val s = controller.state.value
            assertTrue("disparou sem wake word: $s", s !is AssistantState.Capturing)
            Thread.sleep(100)
        }
        assertEquals(0, server.requestCount)
    }
}
