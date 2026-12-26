package com.tiago.androidassistant.llm

import com.tiago.androidassistant.net.CleartextPolicy
import com.tiago.androidassistant.net.OpenAiEndpoints
import com.tiago.androidassistant.net.RetryPolicy
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.FlowCollector
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import okhttp3.Call
import okhttp3.ConnectionPool
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import okhttp3.RequestBody.Companion.toRequestBody
import java.io.IOException
import java.io.InterruptedIOException
import java.net.SocketTimeoutException
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicReference

/**
 * Cliente OpenAI-compatible: `POST {baseUrl}/v1/chat/completions` com
 * `stream: true` e leitura de SSE (`data: {...}` até `data: [DONE]`).
 *
 * [cleartextPolicy] bloqueia HTTP sem criptografia em release; o build debug passa
 * [CleartextPolicy.AllowCleartext] para LiteLLM local.
 */
class OpenAiChatClient(
    httpClient: OkHttpClient = defaultHttpClient(),
    private val cleartextPolicy: CleartextPolicy = CleartextPolicy.HttpsOnly,
    private val retryPolicy: RetryPolicy = RetryPolicy.None,
) : ChatClient {

    /** Marca na requisição se ela chegou a ser escrita numa conexão (ver [RetryPolicy.ioDelayMs]). */
    private class SendMark {
        @Volatile var sent = false
    }

    private val httpClient: OkHttpClient = httpClient.newBuilder()
        .addNetworkInterceptor { chain ->
            // A cadeia de rede só roda com conexão estabelecida: daqui em diante o servidor pode ter o pedido.
            chain.request().tag(SendMark::class.java)?.sent = true
            chain.proceed(chain.request())
        }
        .build()

    override fun streamChat(config: LlmConfig, messages: List<ChatMessage>): Flow<ChatChunk> =
        streamChat(config, messages) { }

    /**
     * Só texto: sem ferramentas no request. Se mesmo assim o servidor encerrar com
     * `finish_reason=tool_calls`, vira [LlmException.Stream] (contrato anterior ao ADR 0024).
     */
    override fun streamChat(
        config: LlmConfig,
        messages: List<ChatMessage>,
        onRetry: (RetryNotice) -> Unit,
    ): Flow<ChatChunk> = streamEvents(config, messages, emptyList(), onRetry).map { event ->
        when (event) {
            is ChatEvent.Text -> ChatChunk(event.delta)
            is ChatEvent.ToolCalls -> throw finishReasonError(FINISH_TOOL_CALLS)
        }
    }

    override fun streamEvents(
        config: LlmConfig,
        messages: List<ChatMessage>,
        tools: List<ToolDefinition>,
        onRetry: (RetryNotice) -> Unit,
    ): Flow<ChatEvent> = flow {
        val url = chatCompletionsUrl(config.baseUrl, cleartextPolicy)
        if (url == null) {
            val parsed = config.baseUrl.trim().trimEnd('/').toHttpUrlOrNull()
            if (parsed != null && !cleartextPolicy.allows(parsed)) {
                throw LlmException.Protocol(CleartextPolicy.CLEARTEXT_NOT_ALLOWED_MESSAGE)
            }
            throw LlmException.Protocol("URL base inválida: \"${config.baseUrl}\"")
        }
        if (config.model.isBlank()) {
            throw LlmException.Protocol("Modelo não configurado")
        }

        val request = buildRequest(url, config, messages, tools)
        val current = AtomicReference<Call?>(null)
        // Cancela a chamada HTTP assim que a coroutine coletora for cancelada (teto da resposta,
        // "Cancelar", fechar a sessão), desbloqueando execute()/leituras pendentes no socket. Um
        // filho que espera o cancelamento roda noutra thread do IO, enquanto esta está presa no
        // socket; `invokeOnCompletion` só dispararia quando a leitura bloqueada terminasse
        // (até o readTimeout de 60 s com o servidor travado).
        coroutineScope {
            val canceller = launch(start = CoroutineStart.UNDISPATCHED) {
                try {
                    awaitCancellation()
                } finally {
                    current.get()?.cancel()
                }
            }
            try {
                streamResponse(request, current, onRetry, config.turnBudgetMs)
            } finally {
                canceller.cancel()
            }
        }
    }.flowOn(Dispatchers.IO)

    private suspend fun FlowCollector<ChatEvent>.streamResponse(
        request: Request,
        current: AtomicReference<Call?>,
        onRetry: (RetryNotice) -> Unit,
        budgetMs: Long?,
    ) {
        val response = executeWithRetry(request, current, onRetry, budgetMs)
        response.use { resp ->
            if (!resp.isSuccessful) {
                val body = try {
                    resp.body?.string().orEmpty()
                } catch (e: IOException) {
                    currentCoroutineContext().ensureActive()
                    ""
                }
                throw LlmException.Http(resp.code, body.trim().take(MAX_ERROR_BODY_CHARS), resp.header("Retry-After"))
            }
            val body = resp.body ?: throw LlmException.Protocol("Resposta sem corpo")
            val source = body.source()
            val toolCalls = ToolCallAssembler()
            while (true) {
                currentCoroutineContext().ensureActive()
                val line = try {
                    source.readUtf8Line()
                } catch (e: IOException) {
                    currentCoroutineContext().ensureActive()
                    throw mapIOException(e)
                } ?: break
                val data = extractSseData(line) ?: continue
                if (data == DONE_MARKER) break
                val chunk = parseChunk(data)
                chunk.delta?.takeIf { it.isNotEmpty() }?.let { emit(ChatEvent.Text(it)) }
                chunk.toolCalls?.forEachIndexed { position, piece -> toolCalls.accept(piece, position) }
                val finishReason = chunk.finishReason?.takeIf { it.isNotBlank() } ?: continue
                when (finishReason.lowercase()) {
                    // Alguns gateways encerram com "stop" mesmo depois de pedaços de tool_calls.
                    FINISH_STOP -> break
                    FINISH_TOOL_CALLS -> {
                        if (toolCalls.isEmpty()) {
                            throw LlmException.Protocol("O servidor pediu ferramentas sem dizer quais.")
                        }
                        break
                    }
                    else -> throw finishReasonError(finishReason)
                }
            }
            if (!toolCalls.isEmpty()) emit(ChatEvent.ToolCalls(toolCalls.build()))
        }
    }

    /**
     * Executa o POST com no máximo [RetryPolicy.maxRetries] repetições, **só antes de haver uma
     * resposta aproveitável**: falha de conexão sem envio ou HTTP 429/5xx (ADR 0020). Depois de um
     * 2xx, de timeout de leitura, de 4xx (401/422...) ou de qualquer byte do corpo SSE, nunca
     * repete. Devolve a resposta (2xx, ou o erro final que o chamador converte em
     * [LlmException.Http]).
     */
    private suspend fun executeWithRetry(
        request: Request,
        current: AtomicReference<Call?>,
        onRetry: (RetryNotice) -> Unit,
        budgetMs: Long?,
    ): Response {
        val budget = budgetMs ?: retryPolicy.totalBudgetMs
        val startedAt = retryPolicy.nowMs()
        val attemptMs = httpClient.connectTimeoutMillis.toLong()
        var retries = 0
        while (true) {
            val mark = SendMark()
            val call = httpClient.newCall(request.newBuilder().tag(SendMark::class.java, mark).build())
            current.set(call)
            // Cancelado entre uma tentativa e outra: o canceller já passou, cancela aqui.
            currentCoroutineContext().ensureActive()
            var waitMs = 0L
            try {
                val response = call.execute()
                if (response.isSuccessful) return response
                val delayMs = retryPolicy.httpDelayMs(response.code, response.header("Retry-After"), retries + 1)
                if (delayMs == null || !retryPolicy.fitsBudget(startedAt, delayMs, attemptMs, budget)) return response
                response.close()
                waitMs = delayMs
            } catch (e: IOException) {
                currentCoroutineContext().ensureActive()
                val delayMs = retryPolicy.ioDelayMs(e, retries + 1, mark.sent)
                if (delayMs == null || !retryPolicy.fitsBudget(startedAt, delayMs, attemptMs, budget)) {
                    throw mapIOException(e)
                }
                waitMs = delayMs
            }
            retries++
            onRetry(RetryNotice(attempt = retries + 1, delayMs = waitMs))
            retryPolicy.sleep(waitMs) // cancelável: cancelar a coroutine interrompe a espera
        }
    }

    private fun buildRequest(
        url: String,
        config: LlmConfig,
        messages: List<ChatMessage>,
        tools: List<ToolDefinition>,
    ): Request {
        val jsonBody = json.encodeToString(JsonObject.serializer(), requestJson(config, messages, tools))
            .toRequestBody(JSON_MEDIA_TYPE)

        return Request.Builder()
            .url(url)
            .post(jsonBody)
            .header("Accept", "text/event-stream")
            .apply {
                val apiKey = config.apiKey?.trim().orEmpty()
                if (apiKey.isNotEmpty()) {
                    header("Authorization", "Bearer $apiKey")
                }
            }
            .build()
    }

    private fun parseChunk(data: String): ParsedChunk {
        val parsed = try {
            json.decodeFromString(StreamResponse.serializer(), data)
        } catch (e: SerializationException) {
            throw LlmException.Protocol(
                message = "O servidor enviou uma resposta inválida.",
                cause = e,
                diagnostic = "Evento SSE inválido: ${data.take(120)}",
            )
        }
        parsed.error?.let { throw streamError(it) }
        val choice = parsed.choices.firstOrNull()
        return ParsedChunk(
            delta = choice?.delta?.content,
            finishReason = choice?.finishReason,
            toolCalls = choice?.delta?.toolCalls,
        )
    }

    private fun streamError(error: StreamError): LlmException.Stream {
        val message = error.message?.trim().orEmpty()
        if (message.isNotEmpty()) return LlmException.Stream(message.take(MAX_ERROR_MESSAGE_CHARS))
        val code = (error.code as? JsonPrimitive)?.contentOrNull?.trim().orEmpty()
        val type = error.type?.trim().orEmpty()
        val fallback = listOf(type, code).filter { it.isNotEmpty() }.joinToString(" ")
        return LlmException.Stream(
            (fallback.ifEmpty { "Erro no servidor durante a resposta" }).take(MAX_ERROR_MESSAGE_CHARS),
        )
    }

    private fun finishReasonError(reason: String): LlmException.Stream = when (reason.lowercase()) {
        "length" -> LlmException.Stream("Resposta truncada: limite de tamanho atingido.")
        "content_filter" -> LlmException.Stream("Resposta bloqueada pelo filtro de conteúdo do servidor.")
        else -> LlmException.Stream("Resposta encerrada pelo servidor ($reason).")
    }

    private fun mapIOException(e: IOException): LlmException = when (e) {
        is SocketTimeoutException, is InterruptedIOException -> LlmException.Timeout(e)
        else -> LlmException.Network(e)
    }

    @Serializable
    private data class StreamResponse(
        val choices: List<StreamChoice> = emptyList(),
        val error: StreamError? = null,
    )

    @Serializable
    private data class StreamError(
        val message: String? = null,
        val type: String? = null,
        val code: JsonElement? = null,
    )

    @Serializable
    private data class StreamChoice(
        val delta: Delta? = null,
        @SerialName("finish_reason") val finishReason: String? = null,
    )

    /** `reasoning_content`, `provider_specific_fields` (ex.: `mcp_list_tools`) etc. são ignorados. */
    @Serializable
    private data class Delta(
        val content: String? = null,
        @SerialName("tool_calls") val toolCalls: List<ToolCallDelta>? = null,
    )

    private data class ParsedChunk(
        val delta: String?,
        val finishReason: String?,
        val toolCalls: List<ToolCallDelta>?,
    )

    companion object {
        private const val DONE_MARKER = "[DONE]"
        private const val FINISH_STOP = "stop"
        internal const val FINISH_TOOL_CALLS = "tool_calls"
        private const val MAX_ERROR_BODY_CHARS = 500
        private const val MAX_ERROR_MESSAGE_CHARS = 300
        private val JSON_MEDIA_TYPE = "application/json; charset=utf-8".toMediaType()

        internal val json = Json {
            ignoreUnknownKeys = true
            explicitNulls = false
            encodeDefaults = true
        }

        /**
         * Cliente padrão com timeouts para uso no app. Não segue redirects que trocam de
         * protocolo (https→http ou http→https): no mesmo host o OkHttp reenviaria o
         * `Authorization`, e um https→http mandaria a chave em claro, contornando a política de
         * HTTPS de release. O 3xx vira [LlmException.Http].
         */
        fun defaultHttpClient(): OkHttpClient = OkHttpClient.Builder()
            .followSslRedirects(false)
            // O OkHttp reenvia o POST uma vez se a conexão (velha do pool) cair sem resposta; mantido
            // por decisão de produto (ADR 0020). Keep-alive de 60 s evita reaproveitar conexão
            // que NAT/proxy já derrubou; connect de 10 s: rede ruim falha (ou repete) logo.
            .retryOnConnectionFailure(true)
            .connectionPool(ConnectionPool(5, 60, TimeUnit.SECONDS))
            .connectTimeout(10, TimeUnit.SECONDS)
            .writeTimeout(15, TimeUnit.SECONDS)
            .readTimeout(60, TimeUnit.SECONDS)
            .build()

        /**
         * Monta a URL de `/v1/chat/completions` a partir de [baseUrl].
         *
         * Remove espaços e barras finais; se a base já terminar em `/v1`, não
         * duplica o segmento. Retorna null se a URL não for válida ou se usar
         * HTTP sem criptografia fora de [policy] (release = só HTTPS).
         */
        fun chatCompletionsUrl(
            baseUrl: String,
            policy: CleartextPolicy = CleartextPolicy.HttpsOnly,
        ): String? = OpenAiEndpoints.chatCompletions(baseUrl, policy)

        /**
         * Extrai o payload de uma linha SSE. Retorna null para linhas vazias,
         * comentários (`:`) e outros campos SSE (`event:`, `id:`, `retry:`).
         */
        internal fun extractSseData(line: String): String? {
            val trimmed = line.trim()
            if (trimmed.isEmpty() || trimmed.startsWith(":")) return null
            if (!trimmed.startsWith("data:")) return null
            val data = trimmed.removePrefix("data:").trim()
            return data.ifEmpty { null }
        }
    }
}
