package com.tiago.androidassistant.agent

import com.tiago.androidassistant.llm.ToolCall
import com.tiago.androidassistant.net.CleartextPolicy
import com.tiago.androidassistant.net.OpenAiEndpoints
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.SocketPolicy
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.util.concurrent.TimeUnit

/**
 * `/mcp-rest/tools/call` e `/v1/search/perplexity_search` contra um servidor fake (sem LLM real
 * nem segredos) e a guarda na execução (ADR 0024).
 */
class LiteLlmAgentToolsTest {

    private lateinit var server: MockWebServer
    private val logs = mutableListOf<String>()
    private lateinit var tools: LiteLlmAgentTools

    @Before
    fun setUp() {
        server = MockWebServer()
        server.start()
        tools = LiteLlmAgentTools(LiteLlmToolClient(cleartextPolicy = CleartextPolicy.AllowCleartext), log = { logs += it })
    }

    @After
    fun tearDown() {
        server.shutdown()
    }

    private fun base(suffix: String = "") = "http://${server.hostName}:${server.port}$suffix"

    private fun turn(mode: AgentMode = AgentMode.LOCKED, baseUrl: String = base(), servers: List<String> = listOf("ha")) =
        AgentTurn(mode, baseUrl, AgentProfile("leve", "sk-fake", servers, webSearch = true, toolsEnabled = true))

    private fun json(body: String) = MockResponse().setHeader("Content-Type", "application/json").setBody(body)

    @Test
    fun `executa ferramenta MCP de leitura por mcp-rest com servidor e nome sem prefixo`() = runBlocking {
        server.enqueue(json("""{"content":[{"type":"text","text":"Sala: 23 °C"},{"type":"image","data":"x"},{"type":"text","text":"Luz: ligada"}],"isError":false}"""))
        val outcome = tools.run(ToolCall("c1", "ha-homeassistant__GetLiveContext", """{"area":"Sala"}"""), turn(baseUrl = base("/v1/")))
        assertEquals(ToolOutcome("Sala: 23 °C\nLuz: ligada"), outcome)

        val request = server.takeRequest(2, TimeUnit.SECONDS)!!
        assertEquals("/mcp-rest/tools/call", request.path)
        assertEquals("Bearer sk-fake", request.getHeader("Authorization"))
        val body = Json.parseToJsonElement(request.body.readUtf8()).jsonObject
        assertEquals("ha", body["server_id"]!!.jsonPrimitive.content)
        assertEquals("homeassistant__GetLiveContext", body["name"]!!.jsonPrimitive.content)
        assertEquals("Sala", body["arguments"]!!.jsonObject["area"]!!.jsonPrimitive.content)
        assertFalse("log sem argumentos nem resultado", logs.any { "Sala" in it || "sk-fake" in it })
    }

    @Test
    fun `isError do MCP volta como erro para o modelo`() = runBlocking {
        server.enqueue(json("""{"content":[{"type":"text","text":"entidade não encontrada"}],"isError":true}"""))
        val outcome = tools.run(ToolCall("c1", "ha-homeassistant__GetLiveContext", "{}"), turn())
        assertTrue(outcome.isError)
        assertFalse(outcome.denied)
        assertEquals("entidade não encontrada", outcome.content)
    }

    @Test
    fun `bloqueado recusa escrita sem chamar o servidor`() = runBlocking {
        val outcome = tools.run(ToolCall("c1", "ha-homeassistant__HassTurnOn", """{"name":"luz"}"""), turn())
        assertTrue(outcome.denied)
        assertTrue(outcome.isError)
        assertEquals(0, server.requestCount)
        val unknown = tools.run(ToolCall("c2", "solicitar_desbloqueio", "{}"), turn())
        assertEquals(ToolOutcome(ToolMessages.UNKNOWN_TOOL, isError = true, denied = true), unknown)
        assertEquals(0, server.requestCount)
    }

    @Test
    fun `403 e outros status viram erro curto sem o corpo da resposta`() = runBlocking {
        server.enqueue(MockResponse().setResponseCode(403).setBody("""{"detail":"key sem acesso ao servidor interno-xyz"}"""))
        server.enqueue(MockResponse().setResponseCode(422).setBody("""{"error":{"type":"budget_exceeded"}}"""))
        server.enqueue(MockResponse().setResponseCode(502))
        val forbidden = tools.run(ToolCall("c1", "ha-llm__GetDateTime", "{}"), turn())
        assertTrue(forbidden.isError)
        assertTrue(forbidden.content.contains("403"))
        assertFalse(forbidden.content.contains("interno-xyz"))
        assertTrue(tools.run(ToolCall("c2", "ha-llm__GetDateTime", "{}"), turn()).content.contains("Orçamento"))
        assertTrue(tools.run(ToolCall("c3", "ha-llm__GetDateTime", "{}"), turn()).content.contains("502"))
    }

    @Test
    fun `MCP fora do ar vira erro de conexao como resultado`() = runBlocking {
        server.enqueue(MockResponse().setSocketPolicy(SocketPolicy.DISCONNECT_AT_START))
        val outcome = tools.run(ToolCall("c1", "ha-llm__GetDateTime", "{}"), turn())
        assertTrue(outcome.isError)
        assertTrue(outcome.content.contains(LiteLlmToolClient.NETWORK_MESSAGE))
    }

    @Test
    fun `argumentos invalidos nao chamam o servidor`() = runBlocking {
        val outcome = tools.run(ToolCall("c1", "ha-llm__GetDateTime", "{nao é json"), turn())
        assertEquals(ToolOutcome(ToolMessages.INVALID_ARGUMENTS, isError = true), outcome)
        assertEquals(0, server.requestCount)
    }

    @Test
    fun `resultado grande e cortado`() = runBlocking {
        val small = LiteLlmAgentTools(LiteLlmToolClient(cleartextPolicy = CleartextPolicy.AllowCleartext), maxResultChars = 10)
        server.enqueue(json("""{"content":[{"type":"text","text":"${"a".repeat(50)}"}],"isError":false}"""))
        val outcome = small.run(ToolCall("c1", "ha-homeassistant__GetLiveContext", "{}"), turn())
        assertEquals("a".repeat(10) + LiteLlmAgentTools.TRUNCATED_SUFFIX, outcome.content)
    }

    @Test
    fun `buscar_web chama a busca do LiteLLM e formata os resultados`() = runBlocking {
        server.enqueue(
            json(
                """{"results":[{"title":"Previsão SP","url":"https://tempo.example/sp","snippet":"Chuva à tarde","date":"2026-12-25"},""" +
                    """{"title":"","url":"","snippet":"Sem título"}]}""",
            ),
        )
        val outcome = tools.run(ToolCall("c1", "buscar_web", """{"consulta":"chuva em São Paulo"}"""), turn())
        assertFalse(outcome.isError)
        assertEquals(
            "1. Previsão SP (2026-12-25): Chuva à tarde — https://tempo.example/sp\n2. (sem título): Sem título",
            outcome.content,
        )
        val request = server.takeRequest(2, TimeUnit.SECONDS)!!
        assertEquals("/v1/search/perplexity_search", request.path)
        val body = Json.parseToJsonElement(request.body.readUtf8()).jsonObject
        assertEquals("chuva em São Paulo", body["query"]!!.jsonPrimitive.content)
        assertEquals(LiteLlmAgentTools.SEARCH_RESULTS, body["max_results"]!!.jsonPrimitive.int)
        assertTrue(body.containsKey("max_tokens_per_page"))
    }

    @Test
    fun `buscar_web sem consulta ou com resposta invalida vira erro`() = runBlocking {
        assertEquals(ToolOutcome(ToolMessages.INVALID_ARGUMENTS, isError = true), tools.run(ToolCall("c1", "buscar_web", "{}"), turn()))
        server.enqueue(json("""{"outro":1}"""))
        assertTrue(tools.run(ToolCall("c2", "buscar_web", """{"query":"x"}"""), turn()).isError)
        server.enqueue(json("""{"results":[]}"""))
        assertEquals("Nenhum resultado encontrado.", tools.run(ToolCall("c3", "buscar_web", """{"q":"x"}"""), turn()).content)
    }

    @Test
    fun `release recusa http sem chamar o servidor`() = runBlocking {
        val https = LiteLlmAgentTools(LiteLlmToolClient(cleartextPolicy = CleartextPolicy.HttpsOnly))
        val outcome = https.run(ToolCall("c1", "ha-llm__GetDateTime", "{}"), turn())
        assertTrue(outcome.isError)
        assertTrue(outcome.content.contains("https"))
        assertEquals(0, server.requestCount)
    }

    @Test
    fun `cancelar a ferramenta cancela a chamada HTTP`() = runBlocking {
        server.enqueue(MockResponse().setSocketPolicy(SocketPolicy.NO_RESPONSE))
        val started = System.nanoTime()
        val result = withTimeoutOrNull(300) { tools.run(ToolCall("c1", "ha-llm__GetDateTime", "{}"), turn()) }
        assertNull(result)
        assertTrue("cancelou rápido", System.nanoTime() - started < TimeUnit.SECONDS.toNanos(5))
    }

    @Test
    fun `endpoints novos seguem a politica de HTTPS`() {
        assertEquals("https://h/mcp-rest/tools/call", OpenAiEndpoints.mcpToolsCall("https://h/v1/"))
        assertEquals("https://h/litellm/mcp-rest/tools/call", OpenAiEndpoints.mcpToolsCall("https://h/litellm"))
        assertEquals("https://h/v1/search/perplexity_search", OpenAiEndpoints.search("https://h", "perplexity_search"))
        assertNull(OpenAiEndpoints.mcpToolsCall("http://h"))
        assertNull(OpenAiEndpoints.search("http://h", "perplexity_search"))
        assertNull(OpenAiEndpoints.search("https://h", "a/b"))
        assertEquals(
            "http://h:4000/mcp-rest/tools/call",
            OpenAiEndpoints.mcpToolsCall("http://h:4000/v1", CleartextPolicy.AllowCleartext),
        )
    }
}
