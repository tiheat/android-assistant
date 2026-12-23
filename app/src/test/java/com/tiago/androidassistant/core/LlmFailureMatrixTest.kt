package com.tiago.androidassistant.core

import com.tiago.androidassistant.audio.stt.SpeechRecognizer
import com.tiago.androidassistant.audio.tts.SpeechSynthesizer
import com.tiago.androidassistant.audio.tts.TtsEvent
import com.tiago.androidassistant.audio.vad.VoiceActivityDetector
import com.tiago.androidassistant.audio.wake.WakeWordDetector
import com.tiago.androidassistant.data.AppSettings
import com.tiago.androidassistant.llm.LlmException
import com.tiago.androidassistant.llm.OpenAiChatClient
import com.tiago.androidassistant.net.CleartextPolicy
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.SocketPolicy
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Before
import org.junit.Test
import java.util.concurrent.TimeUnit

/**
 * Matriz de falhas de rede/LLM (issue #30) com o `OpenAiChatClient` **real** falando SSE com um
 * servidor fake (MockWebServer) e o [AssistantController] real no caminho de texto: o que o
 * usuário vê (aviso, estado da resposta) para SSE lento, queda no meio do stream, HTTP
 * 401/422 (orçamento do LiteLLM)/429/5xx, timeout, resposta vazia e a volta depois de uma falha.
 *
 * Decisão registrada (ADR 0017): o app **não** faz retry automático — a falha vira aviso e a
 * "reconexão" é o próximo turno. Única exceção, do transporte: o OkHttp reenvia o POST uma vez
 * quando a conexão cai antes de qualquer resposta (`retryOnConnectionFailure=true`, mantido por
 * decisão do usuário; política de retry mais ampla fica para uma sessão separada). Os testes
 * travam isso contando os pedidos que chegam ao servidor.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class LlmFailureMatrixTest {

    private lateinit var server: MockWebServer
    private val scopes = mutableListOf<CoroutineScope>()

    @Before
    fun setUp() {
        server = MockWebServer().apply { start() }
    }

    @After
    fun tearDown() {
        scopes.forEach { it.cancel() }
        server.shutdown()
    }

    private val baseUrl get() = "http://${server.hostName}:${server.port}"

    private fun sseBody(vararg deltas: String, done: Boolean = true): String = buildString {
        for (d in deltas) append("data: {\"choices\":[{\"delta\":{\"content\":\"$d\"}}]}\n\n")
        if (done) append("data: [DONE]\n\n")
    }

    private fun sse(vararg deltas: String) = MockResponse()
        .setHeader("Content-Type", "text/event-stream")
        .setBody(sseBody(*deltas))

    private fun http(status: Int, body: String = "{\"error\":{\"message\":\"segredo do servidor\"}}") =
        MockResponse().setResponseCode(status).setHeader("Content-Type", "application/json").setBody(body)

    private val budgetBody =
        "{\"error\":{\"message\":\"Budget has been exceeded! Current cost: 1.02, Max budget: 1.0\"," +
            "\"type\":\"budget_exceeded\",\"param\":null,\"code\":\"400\"}}"

    private object NoEngines : VoiceEngineLoader {
        override suspend fun ensureModels(onProgress: (Float?) -> Unit, downloadMode: ModelDownloadMode) = Unit
        override fun requiresDownload() = false
        override suspend fun loadWake(): WakeWordDetector = error("sem voz neste teste")
        override suspend fun loadVad(): VoiceActivityDetector = error("sem voz neste teste")
        override suspend fun loadRecognizer(): SpeechRecognizer = error("sem voz neste teste")
    }

    private object NoMic : Microphone {
        override val failures = emptyFlow<String>()
        override fun start(onSamples: (FloatArray) -> Unit) = Unit
        override fun stop() = Unit
    }

    private object SilentSynth : SpeechSynthesizer {
        override val events = MutableSharedFlow<TtsEvent>()
        override val isReady = MutableStateFlow(true)
        override val isSpeaking = MutableStateFlow(false)
        override fun speak(text: String) = Unit
        override fun stop() = Unit
        override fun release() = Unit
    }

    private fun controller(
        http: OkHttpClient = OpenAiChatClient.defaultHttpClient(),
        config: AssistantConfig = AssistantConfig(),
    ): AssistantController {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default.limitedParallelism(1)).also { scopes += it }
        return AssistantController(
            scope = scope,
            engineLoader = NoEngines,
            microphone = NoMic,
            chatClient = OpenAiChatClient(http, CleartextPolicy.AllowCleartext),
            synthesizer = SilentSynth,
            settings = { AppSettings(baseUrl = baseUrl, model = "fake-model", apiKey = "sk-teste") },
            config = config,
            deviceLock = DeviceLock.Unlocked,
        )
    }

    /** Resultado visível de um turno por texto: última resposta (ou null se sumiu) e aviso. */
    private data class Outcome(val reply: ConversationMessage?, val notice: String?)

    private fun AssistantController.turn(text: String, timeoutMs: Long = 10_000): Outcome {
        val before = messages.value.count { it.role == MessageRole.USER }
        dismissNotice()
        submitText(text)
        val end = System.currentTimeMillis() + timeoutMs
        while (System.currentTimeMillis() < end) {
            val list = messages.value
            val users = list.count { it.role == MessageRole.USER }
            val streaming = list.any { it.status == MessageStatus.STREAMING }
            val last = list.lastOrNull()
            val done = users > before && !streaming &&
                (notice.value != null || (last?.role == MessageRole.ASSISTANT && last.status == MessageStatus.DONE))
            if (done) {
                Thread.sleep(50) // aviso que vem logo depois da resposta (ex.: TTS)
                val reply = messages.value.lastOrNull()?.takeIf { it.role == MessageRole.ASSISTANT }
                return Outcome(reply, notice.value)
            }
            Thread.sleep(20)
        }
        fail("turno não terminou em $timeoutMs ms: ${messages.value} / ${notice.value}")
        error("inalcançável")
    }

    @Test
    fun `SSE normal completa a resposta com um pedido so`() {
        server.enqueue(sse("Olá, ", "tudo certo."))
        val out = controller().turn("oi")
        assertEquals("Olá, tudo certo.", out.reply?.text)
        assertEquals(MessageStatus.DONE, out.reply?.status)
        assertEquals(null, out.notice)
        assertEquals(1, server.requestCount)
    }

    @Test
    fun `SSE lento mas vivo chega inteiro`() {
        server.enqueue(sse("Resposta ", "que chega ", "devagar.").throttleBody(16, 50, TimeUnit.MILLISECONDS))
        val out = controller().turn("oi", timeoutMs = 20_000)
        assertEquals("Resposta que chega devagar.", out.reply?.text)
        assertEquals(MessageStatus.DONE, out.reply?.status)
    }

    @Test
    fun `queda no meio do stream vira falha de rede sem retry e mantem o parcial`() {
        server.enqueue(
            MockResponse()
                .setHeader("Content-Type", "text/event-stream")
                .setChunkedBody(sseBody("Primeira parte. ", "Segunda parte. ", "Terceira parte. ", "Quarta parte."), 24)
                .setSocketPolicy(SocketPolicy.DISCONNECT_DURING_RESPONSE_BODY),
        )
        val out = controller().turn("oi")
        assertTrue("aviso: ${out.notice}", out.notice!!.startsWith("Erro do LLM: Falha de rede"))
        // O que chegou antes da queda fica na tela marcado como falho (ou some, se nada chegou).
        out.reply?.let { assertEquals(MessageStatus.FAILED, it.status) }
        assertEquals("sem retry automático", 1, server.requestCount)
    }

    @Test
    fun `HTTP 401 orienta a chave sem mostrar o corpo`() {
        server.enqueue(http(401))
        val out = controller().turn("oi")
        assertEquals("Erro do LLM: Chave de API inválida ou sem permissão.", out.notice)
        assertFalse(out.notice!!.contains("segredo"))
        assertEquals(1, server.requestCount)
    }

    @Test
    fun `HTTP 422 budget_exceeded do LiteLLM orienta o orcamento e nao o rate limit`() {
        server.enqueue(http(422, budgetBody))
        val out = controller().turn("oi")
        assertEquals("Erro do LLM: ${LlmException.Http.BUDGET_EXCEEDED_MESSAGE}", out.notice)
        assertTrue(out.notice!!.contains("Orçamento"))
        assertFalse("não é o aviso de rate limit", out.notice!!.contains("Tente novamente em instantes"))
        assertFalse(out.notice!!.contains("Budget has been exceeded"))
        assertEquals("sem retry automático", 1, server.requestCount)
    }

    @Test
    fun `HTTP 422 sem budget_exceeded continua generico`() {
        server.enqueue(http(422, "{\"error\":{\"message\":\"campo invalido\"}}"))
        val out = controller().turn("oi")
        assertEquals("Erro do LLM: Falha na requisição ao servidor (HTTP 422).", out.notice)
    }

    @Test
    fun `HTTP 429 e rate limit transitorio`() {
        server.enqueue(http(429))
        val out = controller().turn("oi")
        assertEquals("Erro do LLM: Limite de uso do servidor atingido. Tente novamente em instantes.", out.notice)
        assertEquals("sem retry automático", 1, server.requestCount)
    }

    @Test
    fun `HTTP 500 e 503 viram erro do servidor`() {
        val c = controller()
        for (status in listOf(500, 503)) {
            server.enqueue(http(status))
            val out = c.turn("oi $status")
            assertEquals("Erro do LLM: Erro no servidor do LLM. Tente novamente em instantes.", out.notice)
        }
        assertEquals(2, server.requestCount)
    }

    @Test
    fun `servidor que nao responde estoura o timeout de leitura`() {
        server.enqueue(MockResponse().setSocketPolicy(SocketPolicy.NO_RESPONSE))
        val http = OpenAiChatClient.defaultHttpClient().newBuilder().readTimeout(500, TimeUnit.MILLISECONDS).build()
        val out = controller(http).turn("oi")
        assertEquals("Erro do LLM: Tempo esgotado ao aguardar resposta do servidor", out.notice)
    }

    @Test
    fun `LLM travado e cortado pelo teto da resposta do controlador`() {
        server.enqueue(MockResponse().setSocketPolicy(SocketPolicy.NO_RESPONSE))
        val out = controller(config = AssistantConfig(replyTimeoutMs = 800)).turn("oi")
        assertEquals(AssistantController.NOTICE_REPLY_TIMEOUT, out.notice)
    }

    @Test
    fun `cancelar com o LLM travado aborta a chamada na hora e nao no readTimeout`() {
        server.enqueue(MockResponse().setSocketPolicy(SocketPolicy.NO_RESPONSE))
        val c = controller() // readTimeout padrão de 60 s
        c.submitText("oi")
        val end = System.currentTimeMillis() + 5_000
        while (c.messages.value.none { it.status == MessageStatus.STREAMING } && System.currentTimeMillis() < end) Thread.sleep(10)
        Thread.sleep(300) // a chamada está presa em execute()
        val t0 = System.nanoTime()
        c.cancelTurn()
        while (c.messages.value.any { it.status == MessageStatus.STREAMING } && System.currentTimeMillis() < end) Thread.sleep(10)
        val ms = (System.nanoTime() - t0) / 1_000_000
        assertTrue("cancelar levou $ms ms", ms < 2_000)
        assertTrue(c.messages.value.none { it.status == MessageStatus.STREAMING })
    }

    @Test
    fun `resposta vazia avisa que o servidor nao retornou texto`() {
        server.enqueue(sse())
        val out = controller().turn("oi")
        assertEquals(AssistantController.NOTICE_EMPTY_REPLY, out.notice)
        assertEquals(null, out.reply)
    }

    @Test
    fun `servidor fora do ar vira falha de rede`() {
        val c = controller()
        server.shutdown()
        val out = c.turn("oi")
        assertTrue("aviso: ${out.notice}", out.notice!!.startsWith("Erro do LLM: Falha de rede"))
    }

    /**
     * Reenvios do transporte quando a conexão cai sem resposta. Decisão aprovada (ADR 0017):
     * manter `retryOnConnectionFailure=true` no `defaultHttpClient()` — o OkHttp reenvia o POST
     * uma vez. Lido da configuração real para a contagem abaixo; a decisão em si é travada em
     * `cliente padrao mantem o reenvio do OkHttp em queda de conexao`.
     */
    private val transportRetries: Int =
        if (OpenAiChatClient.defaultHttpClient().retryOnConnectionFailure) 1 else 0

    @Test
    fun `cliente padrao mantem o reenvio do OkHttp em queda de conexao`() {
        // ADR 0017, decisão 6: mudar isto é decisão de produto (pode duplicar pedidos ao LiteLLM
        // vs. recuperar conexões velhas do pool); atualize o ADR junto.
        assertTrue(OpenAiChatClient.defaultHttpClient().retryOnConnectionFailure)
        assertEquals(1, transportRetries)
    }

    @Test
    fun `depois de uma falha o proximo turno reconecta e responde`() {
        val c = controller()
        server.enqueue(http(503))
        // Conexão cai depois de o servidor ler o pedido (sem resposta), uma vez por tentativa:
        // com o reenvio do OkHttp ligado, a 2ª tentativa também cai e o turno falha do mesmo jeito.
        repeat(1 + transportRetries) {
            server.enqueue(MockResponse().setSocketPolicy(SocketPolicy.DISCONNECT_AFTER_REQUEST))
        }
        server.enqueue(sse("Voltei."))
        val first = c.turn("um")
        assertTrue("1º: $first", first.notice.orEmpty().contains("Erro no servidor"))
        val second = c.turn("dois")
        assertTrue("2º: $second / pedidos=${server.requestCount}", second.notice.orEmpty().startsWith("Erro do LLM:"))
        val ok = c.turn("três")
        assertEquals("Voltei.", ok.reply?.text)
        assertEquals(null, ok.notice)
        // O app não refaz nada sozinho: 1 pedido por turno + os reenvios do transporte na queda.
        val expected = 3 + transportRetries
        assertEquals("pedidos (reenvios do OkHttp: $transportRetries)", expected, server.requestCount)
        // O turno bem-sucedido não leva as falhas como contexto: só user/assistant válidos.
        repeat(expected - 1) { server.takeRequest() }
        val body = server.takeRequest().body.readUtf8()
        assertFalse(body.contains("Erro no servidor"))
    }

    @Test
    fun `cliente real direto - stream cortado lanca Network e nada e repetido`() = runBlocking {
        server.enqueue(
            MockResponse()
                .setHeader("Content-Type", "text/event-stream")
                .setChunkedBody(sseBody("a", "b", "c", "d", "e", "f"), 8)
                .setSocketPolicy(SocketPolicy.DISCONNECT_DURING_RESPONSE_BODY),
        )
        val client = OpenAiChatClient(cleartextPolicy = CleartextPolicy.AllowCleartext)
        val received = mutableListOf<String>()
        try {
            client.streamChat(
                com.tiago.androidassistant.llm.LlmConfig(baseUrl, "m"),
                listOf(com.tiago.androidassistant.llm.ChatMessage("user", "oi")),
            ).toList().forEach { received += it.delta }
            fail("esperava LlmException.Network")
        } catch (e: LlmException.Network) {
            // ok
        }
        assertEquals(1, server.requestCount)
    }
}
