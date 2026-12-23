package com.tiago.androidassistant.llm

import com.tiago.androidassistant.net.CleartextPolicy
import com.tiago.androidassistant.net.OpenAiEndpoints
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
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import okhttp3.Call
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.io.IOException
import java.io.InterruptedIOException
import java.net.SocketTimeoutException
import java.util.concurrent.TimeUnit

/**
 * Cliente OpenAI-compatible: `POST {baseUrl}/v1/chat/completions` com
 * `stream: true` e leitura de SSE (`data: {...}` até `data: [DONE]`).
 *
 * [cleartextPolicy] bloqueia HTTP sem criptografia em release; o build debug passa
 * [CleartextPolicy.AllowCleartext] para LiteLLM local.
 */
class OpenAiChatClient(
    private val httpClient: OkHttpClient = defaultHttpClient(),
    private val cleartextPolicy: CleartextPolicy = CleartextPolicy.HttpsOnly,
) : ChatClient {

    override fun streamChat(config: LlmConfig, messages: List<ChatMessage>): Flow<ChatChunk> = flow {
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

        val request = buildRequest(url, config, messages)
        val call = httpClient.newCall(request)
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
                    call.cancel()
                }
            }
            try {
                streamResponse(call)
            } finally {
                canceller.cancel()
            }
        }
    }.flowOn(Dispatchers.IO)

    private suspend fun FlowCollector<ChatChunk>.streamResponse(call: Call) {
        val response = try {
            call.execute()
        } catch (e: IOException) {
            currentCoroutineContext().ensureActive()
            throw mapIOException(e)
        }
        response.use { resp ->
            if (!resp.isSuccessful) {
                val body = try {
                    resp.body?.string().orEmpty()
                } catch (e: IOException) {
                    currentCoroutineContext().ensureActive()
                    ""
                }
                throw LlmException.Http(resp.code, body.trim().take(MAX_ERROR_BODY_CHARS))
            }
            val body = resp.body ?: throw LlmException.Protocol("Resposta sem corpo")
            val source = body.source()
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
                chunk.delta?.takeIf { it.isNotEmpty() }?.let { emit(ChatChunk(delta = it)) }
                val finishReason = chunk.finishReason?.takeIf { it.isNotBlank() } ?: continue
                if (finishReason.equals("stop", ignoreCase = true)) break
                throw finishReasonError(finishReason)
            }
        }
    }

    private fun buildRequest(url: String, config: LlmConfig, messages: List<ChatMessage>): Request {
        val payloadMessages = buildList {
            val systemPrompt = config.systemPrompt?.trim().orEmpty()
            if (systemPrompt.isNotEmpty()) {
                add(RequestMessage(role = "system", content = systemPrompt))
            }
            messages.forEach { add(RequestMessage(role = it.role, content = it.content)) }
        }
        val requestBody = ChatRequest(
            model = config.model.trim(),
            messages = payloadMessages,
            stream = true,
        )
        val jsonBody = json.encodeToString(ChatRequest.serializer(), requestBody)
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
    private data class RequestMessage(val role: String, val content: String)

    @Serializable
    private data class ChatRequest(
        val model: String,
        val messages: List<RequestMessage>,
        val stream: Boolean,
    )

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

    @Serializable
    private data class Delta(
        val content: String? = null,
    )

    private data class ParsedChunk(
        val delta: String?,
        val finishReason: String?,
    )

    companion object {
        private const val DONE_MARKER = "[DONE]"
        private const val MAX_ERROR_BODY_CHARS = 500
        private const val MAX_ERROR_MESSAGE_CHARS = 300
        private val JSON_MEDIA_TYPE = "application/json; charset=utf-8".toMediaType()

        private val json = Json {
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
            .connectTimeout(15, TimeUnit.SECONDS)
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
