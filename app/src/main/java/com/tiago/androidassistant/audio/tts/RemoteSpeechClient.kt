package com.tiago.androidassistant.audio.tts

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import com.tiago.androidassistant.net.CleartextPolicy
import com.tiago.androidassistant.net.OpenAiEndpoints
import okhttp3.Call
import okhttp3.Callback
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import okhttp3.RequestBody.Companion.toRequestBody
import java.io.IOException
import java.io.InterruptedIOException
import java.net.SocketTimeoutException
import java.util.concurrent.TimeUnit
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

/** Configuração do TTS remoto (`POST {baseUrl}/v1/audio/speech`, OpenAI-compatible). */
data class RemoteTtsConfig(
    val baseUrl: String,
    val model: String,
    val voice: String,
    val instructions: String = "",
    val apiKey: String? = null,
)

/** Falhas do TTS remoto; qualquer uma leva ao fallback on-device. */
sealed class RemoteTtsException(message: String, cause: Throwable? = null) : Exception(message, cause) {
    /**
     * Resposta HTTP não-2xx. [body] é um trecho limitado do corpo, guardado só para diagnóstico
     * em build debug; nunca vai para [message] (logada no fallback) nem para a tela.
     */
    class Http(val code: Int, val body: String = "") : RemoteTtsException("TTS remoto respondeu HTTP $code")

    class Network(cause: Throwable) : RemoteTtsException("Sem conexão com o TTS remoto", cause)

    class Timeout(cause: Throwable? = null) : RemoteTtsException("TTS remoto demorou demais", cause)

    class Protocol(message: String) : RemoteTtsException(message)
}

/** Sintetiza um trecho e devolve PCM 16-bit little-endian mono em [SAMPLE_RATE] Hz. */
fun interface RemoteSpeechClient {
    suspend fun synthesize(config: RemoteTtsConfig, text: String): ByteArray

    companion object {
        /** Taxa do PCM cru do `/v1/audio/speech` da OpenAI (`response_format: pcm`). */
        const val SAMPLE_RATE = 24_000
    }
}

/**
 * Cliente de `POST /v1/audio/speech` com `response_format: pcm` (sem decodificador no
 * aparelho; vai direto para o AudioTrack). Aceita também WAV PCM 16-bit, caso o proxy
 * ignore o formato pedido. Cancelar a coroutine cancela a chamada HTTP.
 */
class OpenAiSpeechClient(
    private val httpClient: OkHttpClient = defaultHttpClient(),
    private val cleartextPolicy: CleartextPolicy = CleartextPolicy.HttpsOnly,
    private val callTimeoutMs: (text: String) -> Long = ::callTimeoutFor,
) : RemoteSpeechClient {

    override suspend fun synthesize(config: RemoteTtsConfig, text: String): ByteArray =
        withContext(Dispatchers.IO) {
            val url = audioSpeechUrl(config.baseUrl, cleartextPolicy) ?: run {
                val parsed = config.baseUrl.trim().trimEnd('/').toHttpUrlOrNull()
                if (parsed != null && !cleartextPolicy.allows(parsed)) {
                    throw RemoteTtsException.Protocol(CleartextPolicy.CLEARTEXT_NOT_ALLOWED_MESSAGE)
                }
                throw RemoteTtsException.Protocol("URL base inválida para o TTS")
            }
            if (config.model.isBlank()) throw RemoteTtsException.Protocol("Modelo de voz não configurado")
            if (config.voice.isBlank()) throw RemoteTtsException.Protocol("Voz não configurada")
            if (text.isBlank()) return@withContext ByteArray(0)

            val payload = SpeechRequest(
                model = config.model.trim(),
                input = text,
                voice = config.voice.trim(),
                instructions = config.instructions.trim().ifEmpty { null },
                responseFormat = "pcm",
            )
            val request = Request.Builder()
                .url(url)
                .post(json.encodeToString(SpeechRequest.serializer(), payload).toRequestBody(JSON_MEDIA_TYPE))
                .header("Accept", "audio/pcm, audio/wav, */*")
                .apply {
                    val key = config.apiKey?.trim().orEmpty()
                    if (key.isNotEmpty()) header("Authorization", "Bearer $key")
                }
                .build()

            val call = httpClient.newCall(request)
            // Teto da chamada inteira cresce com o tamanho da frase (o chunker não limita frases).
            call.timeout().timeout(callTimeoutMs(text), TimeUnit.MILLISECONDS)
            val reply = execute(call)
            if (reply.code !in 200..299) {
                throw RemoteTtsException.Http(reply.code, reply.bytes.decodeToString().trim().take(MAX_ERROR_BODY_CHARS))
            }
            decodePcm(reply.bytes, reply.contentType)
        }

    /** Executa com `enqueue`: cancelar a coroutine cancela a chamada na hora, mesmo bloqueada no socket. */
    private class Reply(val code: Int, val contentType: String?, val bytes: ByteArray)

    private suspend fun execute(call: Call): Reply = suspendCancellableCoroutine { cont ->
        cont.invokeOnCancellation { call.cancel() }
        call.enqueue(object : Callback {
            override fun onFailure(call: Call, e: IOException) {
                cont.resumeWithException(mapIOException(e))
            }

            override fun onResponse(call: Call, response: Response) {
                try {
                    val bytes = response.use { it.body?.bytes() ?: ByteArray(0) }
                    cont.resume(Reply(response.code, response.header("Content-Type"), bytes))
                } catch (e: IOException) {
                    cont.resumeWithException(mapIOException(e))
                }
            }
        })
    }

    @Serializable
    private data class SpeechRequest(
        val model: String,
        val input: String,
        val voice: String,
        val instructions: String? = null,
        @kotlinx.serialization.SerialName("response_format") val responseFormat: String,
    )

    companion object {
        private const val MAX_ERROR_BODY_CHARS = 300
        private val JSON_MEDIA_TYPE = "application/json; charset=utf-8".toMediaType()
        private val json = Json {
            explicitNulls = false
            encodeDefaults = true
        }

        /** Teto mínimo da chamada (frase curta): ~3x o observado no LiteLLM (1,8–2,7 s). */
        const val MIN_CALL_TIMEOUT_MS = 8_000L

        /** Teto máximo: acima disso a frase vai para o TTS do aparelho. */
        const val MAX_CALL_TIMEOUT_MS = 30_000L

        /** Margem por caractere (~4x o tempo de geração medido numa frase de 150 caracteres). */
        const val CALL_TIMEOUT_PER_CHAR_MS = 60L

        /**
         * Teto da chamada para [text]: 8 s até ~130 caracteres, +60 ms por caractere acima
         * disso, limitado a 30 s. O proxy não faz streaming: o áudio só chega quando a frase
         * inteira foi gerada, então frases longas precisam de mais tempo.
         */
        fun callTimeoutFor(text: String): Long =
            (text.length * CALL_TIMEOUT_PER_CHAR_MS).coerceIn(MIN_CALL_TIMEOUT_MS, MAX_CALL_TIMEOUT_MS)

        /**
         * Conexão rápida (sem rede cai logo para o aparelho). O `callTimeout` do cliente é o
         * máximo; cada chamada usa [callTimeoutFor]. O `readTimeout` cobre o silêncio até o
         * primeiro byte, que no proxy sem streaming é a geração inteira.
         *
         * Redirects que trocam de protocolo (https→http ou http→https) não são seguidos: no
         * mesmo host o OkHttp reenviaria o `Authorization`, e um https→http mandaria a chave em
         * claro. O 3xx vira [RemoteTtsException.Http] e a frase cai para o TTS do aparelho.
         */
        fun defaultHttpClient(): OkHttpClient = OkHttpClient.Builder()
            .followSslRedirects(false)
            .connectTimeout(5, TimeUnit.SECONDS)
            .writeTimeout(5, TimeUnit.SECONDS)
            .readTimeout(MAX_CALL_TIMEOUT_MS, TimeUnit.MILLISECONDS)
            .callTimeout(MAX_CALL_TIMEOUT_MS, TimeUnit.MILLISECONDS)
            .build()

        /**
         * `{baseUrl}/v1/audio/speech` pelo [OpenAiEndpoints] (mesma normalização e política de
         * HTTPS do LLM). Null se a URL for inválida ou cleartext fora da [policy].
         */
        fun audioSpeechUrl(baseUrl: String, policy: CleartextPolicy = CleartextPolicy.HttpsOnly): String? =
            OpenAiEndpoints.audioSpeech(baseUrl, policy)

        /** Tipos que nunca são PCM 16-bit: recusados pelo `Content-Type`, sem olhar os bytes. */
        private val NON_PCM_TYPES = listOf(
            "audio/mpeg", "audio/mp3", "audio/ogg", "audio/opus", "audio/aac", "audio/flac",
            "audio/webm", "application/json", "text/",
        )

        /**
         * Decide o formato pelo [contentType] quando presente: mp3/ogg/opus/JSON/texto são erro
         * de protocolo. WAV (`RIFF`) tem o cabeçalho removido (PCM16 mono 24 kHz). O resto é
         * PCM cru e passa direto: os bytes do PCM não são inspecionados, porque qualquer
         * sequência (FF FF, FF E0, 7B...) é uma amostra válida.
         */
        internal fun decodePcm(bytes: ByteArray, contentType: String? = null): ByteArray {
            val type = contentType?.substringBefore(';')?.trim()?.lowercase().orEmpty()
            if (type.isNotEmpty() && NON_PCM_TYPES.any { type.startsWith(it) }) {
                throw RemoteTtsException.Protocol("TTS remoto devolveu formato inesperado ($type, esperado PCM)")
            }
            if (bytes.isEmpty()) throw RemoteTtsException.Protocol("TTS remoto devolveu áudio vazio")
            if (bytes.startsWith("RIFF")) return wavData(bytes)
            return if (bytes.size % 2 == 0) bytes else bytes.copyOf(bytes.size - 1)
        }

        private fun wavData(bytes: ByteArray): ByteArray {
            if (bytes.size < 12 || !bytes.startsWith("WAVE", 8)) throw RemoteTtsException.Protocol("WAV inválido")
            var pos = 12
            var formatOk = false
            while (pos + 8 <= bytes.size) {
                val id = String(bytes, pos, 4, Charsets.US_ASCII)
                val size = bytes.le32(pos + 4)
                val body = pos + 8
                when (id) {
                    "fmt " -> {
                        if (body + 16 > bytes.size) break
                        val audioFormat = bytes.le16(body)
                        val channels = bytes.le16(body + 2)
                        val rate = bytes.le32(body + 4)
                        val bits = bytes.le16(body + 14)
                        formatOk = audioFormat == 1 && channels == 1 && bits == 16 &&
                            rate == RemoteSpeechClient.SAMPLE_RATE
                        if (!formatOk) throw RemoteTtsException.Protocol("WAV fora do formato PCM16 mono 24 kHz")
                    }
                    "data" -> {
                        if (!formatOk) throw RemoteTtsException.Protocol("WAV sem cabeçalho fmt")
                        // Streaming pode mandar tamanho 0/0xFFFFFFFF: usa o que chegou.
                        val end = if (size <= 0 || body + size > bytes.size) bytes.size else body + size
                        val len = (end - body) and 1.inv()
                        return bytes.copyOfRange(body, body + len)
                    }
                }
                if (size < 0) break
                pos = body + size + (size and 1)
            }
            throw RemoteTtsException.Protocol("WAV sem dados")
        }

        private fun ByteArray.startsWith(prefix: String, offset: Int = 0): Boolean {
            if (size < offset + prefix.length) return false
            return prefix.indices.all { this[offset + it] == prefix[it].code.toByte() }
        }

        private fun ByteArray.le16(at: Int): Int = (this[at].toInt() and 0xFF) or ((this[at + 1].toInt() and 0xFF) shl 8)

        private fun ByteArray.le32(at: Int): Int = le16(at) or (le16(at + 2) shl 16)

        private fun mapIOException(e: IOException): RemoteTtsException = when (e) {
            is SocketTimeoutException, is InterruptedIOException -> RemoteTtsException.Timeout(e)
            else -> RemoteTtsException.Network(e)
        }
    }
}
