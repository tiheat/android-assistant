package com.tiago.androidassistant.e2e

import androidx.test.ext.junit.runners.AndroidJUnit4
import com.tiago.androidassistant.core.AssistantConfig
import com.tiago.androidassistant.core.AssistantController
import com.tiago.androidassistant.core.AssistantState
import com.tiago.androidassistant.core.MessageRole
import com.tiago.androidassistant.core.MessageStatus
import com.tiago.androidassistant.llm.LlmException
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Rede/LLM no aparelho: `OpenAiChatClient` real do app (OkHttp no Android, cleartext do build
 * debug) contra o [FakeLlmServer] (SSE), no caminho de voz (sessão escutando, comando por texto
 * para não depender do STT): aviso certo, tom de erro, fala só quando há resposta e volta a
 * escutar. A matriz completa e rápida está em `LlmFailureMatrixTest` (JVM).
 */
@Full
@RunWith(AndroidJUnit4::class)
class E2eLlmDeviceTest {

    @get:Rule
    val artifacts = FailureArtifactsRule()

    private var harness: E2eHarness? = null

    @After
    fun tearDown() {
        harness?.close()
    }

    private fun listening(config: AssistantConfig? = null): E2eHarness =
        E2eHarness(config = config).also {
            harness = it
            it.startListening()
        }

    /**
     * Manda [text] digitado com a escuta ligada e espera a volta a escutar; devolve o aviso final.
     * Texto digitado responde só na tela (ADR 0031): o caminho falado é coberto pelos cenários V-xx.
     */
    private fun E2eHarness.ask(text: String, timeoutMs: Long = 60_000): String? {
        controller.dismissNotice()
        val before = llm.requestCount
        val t = android.os.SystemClock.elapsedRealtime()
        controller.submitText(text)
        val thinking = awaitFirstAt(t, timeoutMs) { it == AssistantState.Thinking }
        waitFor(timeoutMs, "volta a escutar depois de '$text'") { firstAt(thinking) { it == AssistantState.Listening } != null }
        e2eLog("LLM '$text': pedidos=${llm.requestCount - before} aviso=${controller.notice.value} msgs=${controller.messages.value}")
        return controller.notice.value
    }

    private fun E2eHarness.lastReply() = controller.messages.value.lastOrNull()?.takeIf { it.role == MessageRole.ASSISTANT }

    /** L-01: resposta SSE em vários pedaços chega inteira, a escuta volta e o texto digitado não fala (ADR 0031). */
    @Smoke
    @Test
    fun l01_respostaSseCompletaEFalada() {
        val h = listening()
        h.llm.enqueueSse("Claro! ", "São dez horas.")
        assertEquals(null, h.ask("que horas são"))
        assertEquals("Claro! São dez horas.", h.lastReply()?.text)
        assertTrue("texto digitado não fala: ${h.tts.spoken}", h.tts.spoken.isEmpty())
        assertEquals(0, h.cues.errors.get())
    }

    /** L-02: SSE lento (servidor vivo, bytes a conta-gotas) chega inteiro. */
    @Test
    fun l02_sseLentoChegaInteiro() {
        val h = listening()
        h.llm.enqueue(FakeLlmServer.slowSse("Resposta ", "que chega ", "bem devagar.", bytesPerPeriod = 24, periodMs = 120))
        assertEquals(null, h.ask("devagar"))
        assertEquals("Resposta que chega bem devagar.", h.lastReply()?.text)
    }

    /** L-03: queda no meio do stream: parcial marcado como falho, aviso de rede, tom e sem retry do app. */
    @Test
    fun l03_quedaNoMeioDoStream() {
        val h = listening()
        h.llm.enqueue(FakeLlmServer.dropMidStream("Primeira parte. ", "Segunda parte. ", "Terceira parte. ", "Quarta parte."))
        val notice = h.ask("conta uma história")
        assertTrue("aviso: $notice", notice.orEmpty().startsWith("Erro do LLM: Falha de rede"))
        h.lastReply()?.let { assertEquals(MessageStatus.FAILED, it.status) }
        assertTrue(h.cues.errors.get() >= 1)
        assertEquals(1, h.llm.requestCount)
    }

    /**
     * L-04..L-08: HTTP de erro com aviso amigável (sem corpo), tom e volta a escutar. 429/5xx têm
     * 1 retry do app (ADR 0020), então o servidor recebe 2 pedidos nesses casos (a fila repete o
     * erro); 401 e 422 `budget_exceeded` nunca repetem.
     */
    @Smoke
    @Test
    fun l04_errosHttpComAvisoAmigavel() {
        val h = listening()
        // (resposta, aviso, pedidos esperados no turno)
        val cases = listOf(
            Triple({ FakeLlmServer.http(401) }, "Erro do LLM: Chave de API inválida ou sem permissão.", 1),
            Triple({ FakeLlmServer.budgetExceeded() }, "Erro do LLM: ${LlmException.Http.BUDGET_EXCEEDED_MESSAGE}", 1),
            Triple({ FakeLlmServer.http(429) }, "Erro do LLM: Limite de uso do servidor atingido. Tente novamente em instantes.", 2),
            Triple({ FakeLlmServer.http(500) }, "Erro do LLM: Erro no servidor do LLM. Tente novamente em instantes.", 2),
            Triple({ FakeLlmServer.http(503) }, "Erro do LLM: Erro no servidor do LLM. Tente novamente em instantes.", 2),
        )
        cases.forEachIndexed { i, (response, expected, requests) ->
            repeat(requests) { h.llm.enqueue(response()) }
            val requestsBefore = h.llm.requestCount
            val errorsBefore = h.cues.errors.get()
            assertEquals("caso ${i + 1}", expected, h.ask("pergunta ${i + 1}"))
            assertTrue("tom de erro no caso ${i + 1}", h.cues.errors.get() > errorsBefore)
            assertFalse("corpo vazou na tela", h.controller.notice.value.orEmpty().contains("Budget has been exceeded"))
            assertEquals("pedidos no caso ${i + 1}", requests, h.llm.requestCount - requestsBefore)
        }
        assertEquals("1 retry só em 429/5xx", cases.sumOf { it.third }, h.llm.requestCount)
        // Só o orçamento esgotado (422, não passa com o tempo) é falado (ADR 0024); os demais erros
        // ficam no aviso na tela + tom.
        assertEquals(
            "só o aviso de orçamento é falado",
            AssistantController.SPOKEN_BUDGET_EXCEEDED,
            h.tts.spoken.joinToString(" "),
        )
    }

    /** L-09: LLM travado: teto da resposta corta, avisa e volta a escutar (sem esperar o readTimeout de 60 s). */
    @Smoke
    @Test
    fun l09_llmTravadoEstouraOTetoEVoltaAEscutar() {
        val h = listening(AssistantConfig(replyTimeoutMs = 3_000))
        h.llm.enqueue(FakeLlmServer.noResponse())
        val t0 = System.currentTimeMillis()
        assertEquals(AssistantController.NOTICE_REPLY_TIMEOUT, h.ask("trava"))
        val ms = System.currentTimeMillis() - t0
        assertTrue("demorou $ms ms (teto de 3 s)", ms < 15_000)
        assertEquals("sem resposta nunca repete (ADR 0020)", 1, h.llm.requestCount)
    }

    /** L-10: resposta vazia avisa. */
    @Test
    fun l10_respostaVaziaAvisa() {
        val h = listening()
        h.llm.enqueue(FakeLlmServer.sse())
        assertEquals(AssistantController.NOTICE_EMPTY_REPLY, h.ask("nada"))
    }

    /**
     * L-11: depois de uma falha (503 que também falha no retry do mesmo turno), o próximo turno
     * reconecta e responde.
     */
    @Test
    fun l11_reconectaNoProximoTurno() {
        val h = listening()
        h.llm.enqueue(FakeLlmServer.http(503))
        h.llm.enqueue(FakeLlmServer.http(503)) // o retry do mesmo turno também falha
        h.llm.enqueueSse("Voltei.")
        assertTrue(h.ask("um").orEmpty().contains("Erro no servidor"))
        assertEquals(null, h.ask("dois"))
        assertEquals("Voltei.", h.lastReply()?.text)
        assertEquals(3, h.llm.requestCount)
    }

    /** L-15: 503 e depois resposta boa no MESMO turno (1 retry silencioso, ADR 0020). */
    @Test
    fun l15_retryComSucessoNoMesmoTurno() {
        val h = listening()
        h.llm.enqueue(FakeLlmServer.http(503))
        h.llm.enqueueSse("Voltei logo.")
        assertEquals(null, h.ask("tenta"))
        assertEquals("Voltei logo.", h.lastReply()?.text)
        assertEquals(2, h.llm.requestCount)
        assertEquals(0, h.cues.errors.get())
        assertFalse("espera curta não fala o aviso", h.tts.spoken.joinToString(" ").contains("Tentando de novo"))
        assertTrue("texto digitado não fala", h.tts.spoken.isEmpty())
    }

    /**
     * L-16: 429 com Retry-After de 5 s: espera, avisa na tela e responde. Pedido digitado não fala o
     * aviso (ADR 0031); o aviso falado do caminho de voz fica no JVM (`retry longo avisa…`).
     */
    @Test
    fun l16_retryAfterLongoAvisaFalado() {
        val h = listening()
        h.llm.enqueue(FakeLlmServer.http(429).setHeader("Retry-After", "5"))
        h.llm.enqueueSse("Agora foi.")
        val t0 = System.currentTimeMillis()
        assertEquals(null, h.ask("limite"))
        val ms = System.currentTimeMillis() - t0
        assertTrue("esperou o Retry-After ($ms ms)", ms >= 4_500)
        assertEquals(2, h.llm.requestCount)
        assertEquals("Agora foi.", h.lastReply()?.text)
        assertTrue("texto digitado não fala nem o aviso: ${h.tts.spoken}", h.tts.spoken.isEmpty())
    }

    /** L-17: 422 `budget_exceeded` nunca repete (não passa com o tempo). */
    @Test
    fun l17_orcamentoEstouradoNaoRepete() {
        val h = listening()
        h.llm.enqueue(FakeLlmServer.budgetExceeded())
        h.llm.enqueueSse("não deveria ser pedido")
        assertEquals("Erro do LLM: ${LlmException.Http.BUDGET_EXCEEDED_MESSAGE}", h.ask("orçamento"))
        assertEquals(1, h.llm.requestCount)
        assertTrue(h.tts.spoken.none { it.contains("Tentando de novo") })
    }

    /** L-18: servidor sem resposta corta no teto do turno, sem retry (JVM cobre o read timeout de 60 s). */
    @Test
    fun l18_semRespostaNaoRepete() {
        val h = listening(AssistantConfig(replyTimeoutMs = 3_000))
        h.llm.enqueue(FakeLlmServer.noResponse())
        h.llm.enqueueSse("não deveria ser pedido")
        assertEquals(AssistantController.NOTICE_REPLY_TIMEOUT, h.ask("trava"))
        assertEquals(1, h.llm.requestCount)
        assertTrue(h.tts.spoken.none { it.contains("Tentando de novo") })
    }

    /** L-12: servidor fora do ar (conexão recusada) vira aviso de rede. */
    @Test
    fun l12_servidorForaDoAr() {
        val h = listening()
        h.llm.close()
        val notice = h.ask("alô")
        assertTrue("aviso: $notice", notice.orEmpty().startsWith("Erro do LLM: Falha de rede"))
    }

    /** L-13: LLM sem configuração: avisa e não chama a rede. */
    @Test
    fun l13_semConfiguracaoAvisa() {
        val h = listening()
        h.currentSettings = h.currentSettings.copy(baseUrl = "", model = "")
        h.controller.dismissNotice()
        h.controller.submitText("oi")
        assertEquals(AssistantController.NOTICE_NOT_CONFIGURED, h.awaitNotice(30_000))
        h.awaitState(30_000) { it == AssistantState.Listening }
        assertEquals(0, h.llm.requestCount)
    }
}
