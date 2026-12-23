package com.tiago.androidassistant.audio.stt

import com.tiago.androidassistant.llm.LlmException
import com.tiago.androidassistant.net.CleartextPolicy
import com.tiago.androidassistant.net.OpenAiEndpoints
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.Call
import okhttp3.Callback
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.MultipartBody
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import java.io.IOException
import java.io.InterruptedIOException
import java.net.SocketTimeoutException
import java.util.concurrent.TimeUnit
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

/** Modelo de áudio padrão do LiteLLM do usuário (o mais preciso dele em pt-BR). */
const val DEFAULT_REMOTE_STT_MODEL: String = "openai/gpt-transcribe"

/**
 * Destino da transcrição remota. [baseUrl] e [apiKey] são os mesmos do LLM (o proxy
 * LiteLLM atende chat e áudio); [language] ISO-639-1 fixo evita a detecção automática.
 */
data class TranscriptionConfig(
    val baseUrl: String,
    val model: String,
    val apiKey: String? = null,
    val language: String = "pt",
)

/** Transcreve um WAV num servidor (OpenAI-compatible). */
fun interface TranscriptionClient {
    /** [wav]: arquivo WAV completo (cabeçalho + PCM). Devolve o texto cru do servidor. */
    suspend fun transcribe(config: TranscriptionConfig, wav: ByteArray): String
}

/**
 * `POST {baseUrl}/v1/audio/transcriptions` (multipart: `file`, `model`, `language`,
 * `response_format=json`), o contrato da OpenAI que o LiteLLM repassa ao provedor.
 *
 * Erros usam as mesmas classes do chat ([LlmException]): HTTP não-2xx (com a mensagem do
 * servidor resumida), rede, timeout e resposta fora do contrato. Cancelar a coroutine
 * cancela a chamada HTTP.
 *
 * [cleartextPolicy] segue o chat ([OpenAiEndpoints]): release só aceita HTTPS; o build debug
 * passa [CleartextPolicy.AllowCleartext] para LiteLLM local.
 */
class OpenAiTranscriptionClient(
    private val httpClient: OkHttpClient = defaultHttpClient(),
    private val cleartextPolicy: CleartextPolicy = CleartextPolicy.HttpsOnly,
) : TranscriptionClient {

    override suspend fun transcribe(config: TranscriptionConfig, wav: ByteArray): String {
        val url = OpenAiEndpoints.audioTranscriptions(config.baseUrl, cleartextPolicy)
        if (url == null) {
            val parsed = config.baseUrl.trim().trimEnd('/').toHttpUrlOrNull()
            if (parsed != null && !cleartextPolicy.allows(parsed)) {
                throw LlmException.Protocol(CleartextPolicy.CLEARTEXT_NOT_ALLOWED_MESSAGE)
            }
            throw LlmException.Protocol("URL base inválida: \"${config.baseUrl}\"")
        }
        if (config.model.isBlank()) throw LlmException.Protocol("Modelo de transcrição não configurado")
        val call = httpClient.newCall(buildRequest(url, config, wav))
        return suspendCancellableCoroutine { cont ->
            cont.invokeOnCancellation { call.cancel() }
            call.enqueue(object : Callback {
                override fun onFailure(call: Call, e: IOException) {
                    // Cancelado por nós: a continuação já foi cancelada e ignora o resume.
                    cont.resumeWithException(mapIOException(e))
                }

                override fun onResponse(call: Call, response: Response) {
                    val result = runCatching { response.use(::readResponse) }
                    result.fold(cont::resume) { cont.resumeWithException(it) }
                }
            })
        }
    }

    private fun buildRequest(url: String, config: TranscriptionConfig, wav: ByteArray): Request {
        val body = MultipartBody.Builder()
            .setType(MultipartBody.FORM)
            .addFormDataPart("file", "audio.wav", wav.toRequestBody(WAV_MEDIA_TYPE))
            .addFormDataPart("model", config.model.trim())
            .apply { if (config.language.isNotBlank()) addFormDataPart("language", config.language.trim()) }
            .addFormDataPart("response_format", "json")
            .build()
        return Request.Builder()
            .url(url)
            .post(body)
            .header("Accept", "application/json")
            .apply {
                val apiKey = config.apiKey?.trim().orEmpty()
                if (apiKey.isNotEmpty()) header("Authorization", "Bearer $apiKey")
            }
            .build()
    }

    private fun readResponse(response: Response): String {
        val body = try {
            response.body?.string().orEmpty()
        } catch (e: IOException) {
            throw mapIOException(e)
        }
        if (response.code in 300..399) {
            throw LlmException.Protocol(
                "O servidor de transcrição pediu redirecionamento (HTTP ${response.code}); " +
                    "configure a URL base final (https://).",
            )
        }
        if (!response.isSuccessful) throw LlmException.Http(response.code, errorSummary(body))
        return parseTranscription(body)
    }

    companion object {
        private val WAV_MEDIA_TYPE = "audio/wav".toMediaType()
        private const val MAX_ERROR_CHARS = 200
        private val json = Json { ignoreUnknownKeys = true }

        /**
         * Timeouts curtos: é a fala de um comando (dezenas a centenas de KB, 0,6–1,9 s medidos no
         * LiteLLM) e, se o servidor não responder, ainda há a transcrição no aparelho; o teto total
         * limita a espera antes da reserva (e a pausa de 60 s evita repeti-la).
         *
         * Sem redirecionamentos: um 307/308 (inclusive `https://` → `http://`) reenviaria o WAV e a
         * API key para outro destino, possivelmente em claro, fora da `cleartextPolicy`. A resposta
         * 3xx vira erro ([LlmException.Protocol]) e o comando cai na transcrição do aparelho.
         */
        fun defaultHttpClient(): OkHttpClient = OkHttpClient.Builder()
            .followRedirects(false)
            .followSslRedirects(false)
            .connectTimeout(CONNECT_TIMEOUT_S, TimeUnit.SECONDS)
            .writeTimeout(IO_TIMEOUT_S, TimeUnit.SECONDS)
            .readTimeout(IO_TIMEOUT_S, TimeUnit.SECONDS)
            .callTimeout(CALL_TIMEOUT_S, TimeUnit.SECONDS)
            .build()

        internal const val CONNECT_TIMEOUT_S = 5L
        internal const val IO_TIMEOUT_S = 10L
        internal const val CALL_TIMEOUT_S = 12L

        /**
         * Texto da resposta: `{"text": "..."}` (response_format json, padrão) ou texto puro
         * (servidores que ignoram o formato pedido). JSON sem `text` é erro de protocolo.
         */
        internal fun parseTranscription(body: String): String {
            val trimmed = body.trim()
            if (!trimmed.startsWith("{")) return trimmed
            val obj = try {
                json.parseToJsonElement(trimmed).jsonObject
            } catch (e: SerializationException) {
                throw LlmException.Protocol("Resposta de transcrição inválida: ${trimmed.take(120)}", e)
            } catch (e: IllegalArgumentException) {
                throw LlmException.Protocol("Resposta de transcrição inválida: ${trimmed.take(120)}", e)
            }
            val text = obj["text"] as? JsonPrimitive
                ?: throw LlmException.Protocol("Resposta de transcrição sem \"text\": ${trimmed.take(120)}")
            return text.contentOrNull.orEmpty().trim()
        }

        /** `{"error":{"message":"..."}}` (OpenAI/LiteLLM) vira só a mensagem, curta. */
        internal fun errorSummary(body: String): String {
            val trimmed = body.trim()
            val message = runCatching {
                val error = json.parseToJsonElement(trimmed).jsonObject["error"]
                when (error) {
                    is JsonObject -> error["message"]?.jsonPrimitive?.contentOrNull
                    is JsonPrimitive -> error.contentOrNull
                    else -> null
                }
            }.getOrNull()
            return (message ?: trimmed).lineSequence().first().trim().take(MAX_ERROR_CHARS)
        }

        private fun mapIOException(e: IOException): LlmException = when (e) {
            is SocketTimeoutException, is InterruptedIOException -> LlmException.Timeout(e)
            else -> LlmException.Network(e)
        }
    }
}
