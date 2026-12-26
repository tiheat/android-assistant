package com.tiago.androidassistant.llm

import com.tiago.androidassistant.net.CleartextPolicy
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.boolean
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Before
import org.junit.Test
import java.util.concurrent.TimeUnit

/** `tool_calls` no SSE e o corpo do request com ferramentas (ADR 0024). */
class OpenAiChatClientToolsTest {

    private lateinit var server: MockWebServer
    private lateinit var client: OpenAiChatClient

    @Before
    fun setUp() {
        server = MockWebServer()
        server.start()
        client = OpenAiChatClient(cleartextPolicy = CleartextPolicy.AllowCleartext)
    }

    @After
    fun tearDown() {
        server.shutdown()
    }

    private fun config(sessionId: String? = "sessao-1") =
        LlmConfig(baseUrl = "http://${server.hostName}:${server.port}", model = "leve", apiKey = "sk-x", sessionId = sessionId)

    private fun sse(vararg lines: String) = MockResponse()
        .setHeader("Content-Type", "text/event-stream")
        .setBody(lines.joinToString("\n", postfix = "\n"))

    private val tools = listOf(
        ToolDefinition.Mcp("ha", allowedTools = listOf("GetLiveContext")),
        ToolDefinition.Function("buscar_web", "Busca", buildJsonObject { put("type", "object") }),
    )

    @Test
    fun `monta tool_calls de pedacos do SSE e ignora mcp_list_tools e reasoning`() = runBlocking {
        val bigList = "x".repeat(11_000)
        server.enqueue(
            sse(
                """data: {"choices":[{"index":0,"delta":{"role":"assistant","provider_specific_fields":{"mcp_list_tools":[{"name":"$bigList"}]}}}]}""",
                """data: {"choices":[{"index":0,"delta":{"reasoning_content":"pensando..."}}]}""",
                """data: {"choices":[{"index":0,"delta":{"tool_calls":[{"index":0,"id":"call_a","type":"function","function":{"name":"ha-homeassistant__GetLiveContext","arguments":""}}]}}]}""",
                """data: {"choices":[{"index":0,"delta":{"tool_calls":[{"index":0,"function":{"arguments":"{\"area\":"}}]}}]}""",
                """data: {"choices":[{"index":0,"delta":{"tool_calls":[{"index":0,"function":{"arguments":"\"Sala\"}"}}]}}]}""",
                """data: {"choices":[{"index":0,"delta":{"tool_calls":[{"index":1,"id":"call_b","type":"function","function":{"name":"buscar_web","arguments":"{\"consulta\":\"chuva\"}"}}]}}]}""",
                """data: {"choices":[{"index":0,"delta":{},"finish_reason":"tool_calls"}]}""",
                """data: {"choices":[],"usage":{"prompt_tokens":10,"completion_tokens":2}}""",
                "data: [DONE]",
            ),
        )
        val events = client.streamEvents(config(), listOf(ChatMessage("user", "Como está a sala?")), tools).toList()
        assertEquals(1, events.size)
        val calls = (events.single() as ChatEvent.ToolCalls).calls
        assertEquals(
            listOf(
                ToolCall("call_a", "ha-homeassistant__GetLiveContext", """{"area":"Sala"}"""),
                ToolCall("call_b", "buscar_web", """{"consulta":"chuva"}"""),
            ),
            calls,
        )
    }

    @Test
    fun `texto antes do pedido de ferramenta sai como Text e nome repetido nao duplica`() = runBlocking {
        server.enqueue(
            sse(
                """data: {"choices":[{"delta":{"content":"Vou ver."}}]}""",
                """data: {"choices":[{"delta":{"tool_calls":[{"index":0,"id":"c1","function":{"name":"ha-llm__GetDateTime"}}]}}]}""",
                """data: {"choices":[{"delta":{"tool_calls":[{"index":0,"function":{"name":"ha-llm__GetDateTime","arguments":""}}]}}]}""",
                """data: {"choices":[{"delta":{},"finish_reason":"tool_calls"}]}""",
            ),
        )
        val events = client.streamEvents(config(), listOf(ChatMessage("user", "Que horas são?")), tools).toList()
        assertEquals(ChatEvent.Text("Vou ver."), events[0])
        assertEquals(listOf(ToolCall("c1", "ha-llm__GetDateTime", "{}")), (events[1] as ChatEvent.ToolCalls).calls)
    }

    @Test
    fun `tool_calls com finish stop ou sem finish tambem sao entregues`() = runBlocking {
        server.enqueue(
            sse(
                """data: {"choices":[{"delta":{"tool_calls":[{"index":0,"id":"c1","function":{"name":"buscar_web","arguments":"{}"}}]}}]}""",
                """data: {"choices":[{"delta":{},"finish_reason":"stop"}]}""",
            ),
        )
        server.enqueue(sse("""data: {"choices":[{"delta":{"tool_calls":[{"id":"c2","function":{"name":"buscar_web","arguments":"{}"}}]}}]}""", "data: [DONE]"))
        val first = client.streamEvents(config(), listOf(ChatMessage("user", "a")), tools).toList()
        assertEquals("c1", (first.single() as ChatEvent.ToolCalls).calls.single().id)
        val second = client.streamEvents(config(), listOf(ChatMessage("user", "b")), tools).toList()
        assertEquals("c2", (second.single() as ChatEvent.ToolCalls).calls.single().id)
    }

    @Test
    fun `finish tool_calls sem chamadas e erro de protocolo`() = runBlocking {
        server.enqueue(sse("""data: {"choices":[{"delta":{},"finish_reason":"tool_calls"}]}"""))
        try {
            client.streamEvents(config(), listOf(ChatMessage("user", "a")), tools).toList()
            fail("esperava Protocol")
        } catch (e: LlmException.Protocol) {
            assertTrue(e.message!!.contains("ferramentas"))
        }
    }

    @Test
    fun `streamChat so texto continua tratando tool_calls como erro de stream`() = runBlocking {
        server.enqueue(
            sse(
                """data: {"choices":[{"delta":{"tool_calls":[{"index":0,"id":"c1","function":{"name":"x","arguments":"{}"}}]}}]}""",
                """data: {"choices":[{"delta":{},"finish_reason":"tool_calls"}]}""",
            ),
        )
        try {
            client.streamChat(config(), listOf(ChatMessage("user", "a"))).toList()
            fail("esperava Stream")
        } catch (e: LlmException.Stream) {
            assertTrue(e.message!!.contains("tool_calls"))
        }
    }

    @Test
    fun `request leva tools, sessao, no-cache, include_usage e historico de ferramentas`() = runBlocking {
        server.enqueue(sse("""data: {"choices":[{"delta":{"content":"ok"},"finish_reason":"stop"}]}"""))
        val messages = listOf(
            ChatMessage("user", "Como está a sala?"),
            ChatMessage("assistant", "", toolCalls = listOf(ToolCall("c1", "ha-homeassistant__GetLiveContext", """{"area":"Sala"}"""))),
            ChatMessage(ChatMessage.ROLE_TOOL, "Sala: 23 °C", toolCallId = "c1"),
        )
        client.streamEvents(config(), messages, tools).toList()
        val body = Json.parseToJsonElement(server.takeRequest(2, TimeUnit.SECONDS)!!.body.readUtf8()).jsonObject

        assertEquals("sessao-1", body["litellm_session_id"]!!.jsonPrimitive.content)
        assertTrue(body["cache"]!!.jsonObject["no-cache"]!!.jsonPrimitive.boolean)
        assertTrue(body["stream_options"]!!.jsonObject["include_usage"]!!.jsonPrimitive.boolean)

        val sentTools = body["tools"]!!.jsonArray.map { it.jsonObject }
        assertEquals("mcp", sentTools[0]["type"]!!.jsonPrimitive.content)
        assertEquals("ha", sentTools[0]["server_label"]!!.jsonPrimitive.content)
        assertEquals("litellm_proxy/mcp/ha", sentTools[0]["server_url"]!!.jsonPrimitive.content)
        assertEquals("always", sentTools[0]["require_approval"]!!.jsonPrimitive.content)
        assertEquals("GetLiveContext", sentTools[0]["allowed_tools"]!!.jsonArray.single().jsonPrimitive.content)
        assertEquals("function", sentTools[1]["type"]!!.jsonPrimitive.content)
        assertEquals("buscar_web", sentTools[1]["function"]!!.jsonObject["name"]!!.jsonPrimitive.content)

        val sent = body["messages"]!!.jsonArray.map { it.jsonObject }
        val assistant = sent[1]
        assertEquals(JsonNull, assistant["content"])
        val call = assistant["tool_calls"]!!.jsonArray.single().jsonObject
        assertEquals("c1", call["id"]!!.jsonPrimitive.content)
        assertEquals("function", call["type"]!!.jsonPrimitive.content)
        assertEquals("""{"area":"Sala"}""", call["function"]!!.jsonObject["arguments"]!!.jsonPrimitive.content)
        assertEquals("tool", sent[2]["role"]!!.jsonPrimitive.content)
        assertEquals("c1", sent[2]["tool_call_id"]!!.jsonPrimitive.content)
        assertEquals("Sala: 23 °C", sent[2]["content"]!!.jsonPrimitive.content)
    }

    @Test
    fun `sem tools nao manda o campo e sem sessao gera um id avulso`() = runBlocking {
        server.enqueue(sse("""data: {"choices":[{"delta":{"content":"ok"},"finish_reason":"stop"}]}"""))
        client.streamChat(config(sessionId = null), listOf(ChatMessage("user", "oi"))).toList()
        val body = Json.parseToJsonElement(server.takeRequest(2, TimeUnit.SECONDS)!!.body.readUtf8()).jsonObject
        assertNull(body["tools"])
        assertFalse(body["litellm_session_id"]!!.jsonPrimitive.content.isBlank())
        assertNull(body["messages"]!!.jsonArray.single().jsonObject["tool_calls"])
    }

    @Test
    fun `422 budget_exceeded chega antes do stream como Http com aviso de orcamento`() = runBlocking {
        server.enqueue(
            MockResponse().setResponseCode(422)
                .setBody("""{"error":{"message":"Budget has been exceeded","type":"budget_exceeded","code":"400"}}"""),
        )
        try {
            client.streamEvents(config(), listOf(ChatMessage("user", "a")), tools).toList()
            fail("esperava Http")
        } catch (e: LlmException.Http) {
            assertEquals(422, e.status)
            assertTrue(e.isBudgetExceeded)
        }
    }
}
