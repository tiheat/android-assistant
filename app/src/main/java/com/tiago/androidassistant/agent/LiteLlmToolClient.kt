package com.tiago.androidassistant.agent

import com.tiago.androidassistant.llm.LlmException
import com.tiago.androidassistant.llm.OpenAiChatClient
import com.tiago.androidassistant.net.CleartextPolicy
import com.tiago.androidassistant.net.OpenAiEndpoints
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.put
import okhttp3.Call
import okhttp3.Callback
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import java.io.IOException
import java.io.InterruptedIOException
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

/** Resultado de `/mcp-rest/tools/call`: textos do `content` e o `isError` do servidor MCP. */
data class McpCallResult(val text: String, val isError: Boolean)

/** Um resultado de `/v1/search/{tool}`. */
data class SearchResult(val title: String, val url: String, val snippet: String, val date: String?)

/** Falha ao executar uma ferramenta remota; [userMessage] vai ao modelo (nunca o corpo cru). */
class ToolCallException(val userMessage: String, val status: Int? = null, cause: Throwable? = null) :
    Exception(userMessage, cause)

/** Execução remota das ferramentas no LiteLLM (trocável nos testes). */
interface RemoteToolClient {
    suspend fun callMcp(baseUrl: String, apiKey: String, server: String, tool: String, arguments: JsonObject): McpCallResult

    suspend fun search(baseUrl: String, apiKey: String, query: String, maxResults: Int): List<SearchResult>
}

/**
 * [RemoteToolClient] sobre OkHttp, com a mesma política de rede do chat (ADR 0014: só HTTPS em
 * release; sem redirect que troque de protocolo, para a chave não ir em claro). Sem retry
 * (ADR 0020): a ferramenta pode ter efeito e o laço tem teto curto. Cancelar a coroutine cancela a
 * chamada HTTP. Nada de chave, argumentos ou resultado vai para log.
 */
class LiteLlmToolClient(
    private val httpClient: OkHttpClient = OpenAiChatClient.defaultHttpClient(),
    private val cleartextPolicy: CleartextPolicy = CleartextPolicy.HttpsOnly,
    private val searchTool: String = ToolRegistry.LITELLM_SEARCH_TOOL,
) : RemoteToolClient {

    override suspend fun callMcp(
        baseUrl: String,
        apiKey: String,
        server: String,
        tool: String,
        arguments: JsonObject,
    ): McpCallResult {
        val url = OpenAiEndpoints.mcpToolsCall(baseUrl, cleartextPolicy) ?: throw invalidUrl(baseUrl)
        val body = buildJsonObject {
            put("server_id", server)
            put("name", tool)
            put("arguments", arguments)
        }
        val json = post(url, apiKey, body)
        val obj = json as? JsonObject ?: throw invalidResponse()
        val content = (obj["content"] as? JsonArray).orEmpty()
        val text = content.mapNotNull { item ->
            val part = item as? JsonObject ?: return@mapNotNull null
            (part["text"] as? JsonPrimitive)?.contentOrNull
        }.joinToString("\n").trim()
        val isError = (obj["isError"] as? JsonPrimitive)?.booleanOrNull == true
        return McpCallResult(text, isError)
    }

    override suspend fun search(baseUrl: String, apiKey: String, query: String, maxResults: Int): List<SearchResult> {
        val url = OpenAiEndpoints.search(baseUrl, searchTool, cleartextPolicy) ?: throw invalidUrl(baseUrl)
        val body = buildJsonObject {
            put("query", query)
            put("max_results", maxResults)
            put("max_tokens_per_page", SEARCH_TOKENS_PER_PAGE)
        }
        val json = post(url, apiKey, body)
        val results = (json as? JsonObject)?.get("results") as? JsonArray ?: throw invalidResponse()
        return results.mapNotNull { item ->
            val r = item as? JsonObject ?: return@mapNotNull null
            fun field(name: String) = (r[name] as? JsonPrimitive)?.contentOrNull?.trim().orEmpty()
            SearchResult(field("title"), field("url"), field("snippet"), field("date").ifEmpty { null })
        }
    }

    private suspend fun post(url: String, apiKey: String, body: JsonObject): JsonElement {
        val request = Request.Builder()
            .url(url)
            .post(json.encodeToString(JsonObject.serializer(), body).toRequestBody(JSON_MEDIA_TYPE))
            .header("Accept", "application/json")
            .apply { apiKey.trim().takeIf { it.isNotEmpty() }?.let { header("Authorization", "Bearer $it") } }
            .build()
        val (status, text) = execute(httpClient.newCall(request))
        if (status !in 200..299) throw httpError(status, text)
        return try {
            json.parseToJsonElement(text)
        } catch (e: SerializationException) {
            throw invalidResponse(e)
        }
    }

    /**
     * Executa e lê o corpo na thread do OkHttp: cancelar a coroutine cancela a chamada, o que
     * também destrava uma leitura de corpo lenta (o resultado é descartado).
     */
    private suspend fun execute(call: Call): Pair<Int, String> = suspendCancellableCoroutine { cont ->
        cont.invokeOnCancellation { call.cancel() }
        call.enqueue(object : Callback {
            override fun onFailure(call: Call, e: IOException) {
                if (cont.isActive) cont.resumeWithException(ioError(e))
            }

            override fun onResponse(call: Call, response: Response) {
                val result = try {
                    response.use { it.code to it.body?.string().orEmpty() }
                } catch (e: IOException) {
                    if (cont.isActive) cont.resumeWithException(ioError(e))
                    return
                }
                if (cont.isActive) cont.resume(result)
            }
        })
    }

    private fun ioError(e: IOException) =
        ToolCallException(if (e is InterruptedIOException) TIMEOUT_MESSAGE else NETWORK_MESSAGE, cause = e)

    private fun invalidUrl(baseUrl: String): ToolCallException {
        val parsed = OpenAiEndpoints.resolve(baseUrl, "x", CleartextPolicy.AllowCleartext)
        return ToolCallException(
            if (parsed != null && !cleartextPolicy.allowCleartext) CleartextPolicy.CLEARTEXT_NOT_ALLOWED_MESSAGE else "URL base inválida.",
        )
    }

    private fun invalidResponse(cause: Throwable? = null) =
        ToolCallException("O servidor de ferramentas enviou uma resposta inválida.", cause = cause)

    companion object {
        private const val SEARCH_TOKENS_PER_PAGE = 512
        private val JSON_MEDIA_TYPE = "application/json; charset=utf-8".toMediaType()
        private val json = Json { ignoreUnknownKeys = true }

        const val NETWORK_MESSAGE = "Sem conexão com o servidor de ferramentas."
        const val TIMEOUT_MESSAGE = "O servidor de ferramentas não respondeu a tempo."

        /** Mensagem curta por status; o corpo da resposta não vai ao modelo (pode ter detalhes internos). */
        internal fun httpError(status: Int, body: String): ToolCallException {
            val budget = body.contains(LlmException.Http.BUDGET_EXCEEDED_TYPE, ignoreCase = true)
            val message = when {
                budget -> "Orçamento de uso do servidor esgotado."
                status == 401 || status == 403 -> "Sem permissão para esta ferramenta no servidor (HTTP $status)."
                status == 404 -> "Ferramenta ou servidor MCP não encontrado (HTTP 404)."
                status == 429 -> "Limite de uso do servidor atingido (HTTP 429)."
                status in 500..599 -> "O servidor de ferramentas falhou (HTTP $status)."
                else -> "Falha ao chamar a ferramenta (HTTP $status)."
            }
            return ToolCallException(message, status)
        }
    }
}
