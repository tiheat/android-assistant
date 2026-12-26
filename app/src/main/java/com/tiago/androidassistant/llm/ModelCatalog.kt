package com.tiago.androidassistant.llm

import com.tiago.androidassistant.net.CleartextPolicy
import com.tiago.androidassistant.net.OpenAiEndpoints
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import okhttp3.Call
import okhttp3.Callback
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import java.io.IOException
import java.io.InterruptedIOException
import java.net.SocketTimeoutException
import java.security.MessageDigest
import java.util.concurrent.TimeUnit
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

/**
 * Tipo de um modelo do servidor, para o seletor de Configurações (docs/design/configuracoes.md §5.2).
 * Vem do `model_info.mode` do LiteLLM: chat/completion/responses/sem modo → [CHAT],
 * `audio_speech` → [TTS], `audio_transcription` → [STT], o resto → [OTHER].
 */
enum class ModelCategory { CHAT, TTS, STT, OTHER }

/**
 * Um modelo que a chave enxerga (`GET /v1/models`). [category] null: o servidor não disse o tipo e o
 * nome não sugere nenhum. [categoryGuessed]: o tipo veio da heurística pelo nome, não do servidor.
 */
data class ServerModel(val id: String, val category: ModelCategory?, val categoryGuessed: Boolean = false)

/** Lista do servidor; [typed] falso quando o enriquecimento do tipo falhou ou foi negado. */
data class ModelCatalogResult(val models: List<ServerModel>, val typed: Boolean)

/** Lista os modelos que a chave pode usar. Falha da lista vira [LlmException]; a do tipo, não. */
fun interface ModelCatalogClient {
    suspend fun list(config: LlmConfig): ModelCatalogResult
}

/**
 * LiteLLM: `GET /v1/models` é a fonte da lista (respeita a chave virtual); uma chamada a
 * `/model_group/info` (reserva `/model/info`) só lê o `mode` dos ids. Não registra log: URL, chave,
 * host e nomes de modelo nunca saem do processo.
 */
class LiteLlmModelCatalogClient(
    httpClient: OkHttpClient = OkHttpClient(),
    private val cleartextPolicy: CleartextPolicy = CleartextPolicy.HttpsOnly,
    timeoutMs: Long = DEFAULT_TIMEOUT_MS,
) : ModelCatalogClient {

    private val http: OkHttpClient = httpClient.newBuilder()
        .followSslRedirects(false)
        .callTimeout(timeoutMs, TimeUnit.MILLISECONDS)
        .connectTimeout(timeoutMs, TimeUnit.MILLISECONDS)
        .readTimeout(timeoutMs, TimeUnit.MILLISECONDS)
        .build()

    override suspend fun list(config: LlmConfig): ModelCatalogResult = withContext(Dispatchers.IO) {
        val modelsUrl = OpenAiEndpoints.resolve(config.baseUrl, MODELS, cleartextPolicy)
            ?: throw LlmException.Protocol("URL base inválida ou sem HTTPS")
        val key = config.apiKey?.trim().orEmpty()
        val ids = parseModelIds(getOrThrow(modelsUrl, key))
        val modes = enrich(config.baseUrl, key)
        val models = ids.map { id ->
            val fromServer = modes?.get(id)
            when {
                fromServer != null -> ServerModel(id, fromServer.category, categoryGuessed = false)
                else -> guessCategory(id).let { ServerModel(id, it, categoryGuessed = it != null) }
            }
        }
        ModelCatalogResult(models, typed = modes != null)
    }

    /** Lê o `mode` por nome de grupo; `null` quando os dois endpoints falharam. */
    private suspend fun enrich(baseUrl: String, key: String): Map<String, ModeEntry>? {
        for ((path, parser) in listOf(MODEL_GROUP_INFO to ::parseModelGroupInfo, MODEL_INFO to ::parseModelInfo)) {
            val url = OpenAiEndpoints.resolve(baseUrl, path, cleartextPolicy, underV1 = false) ?: return null
            val body = try {
                getOrThrow(url, key)
            } catch (_: LlmException) {
                continue
            }
            parser(body)?.let { return it }
        }
        return null
    }

    private suspend fun getOrThrow(url: String, key: String): String {
        val request = Request.Builder().url(url).get()
            .header("Accept", "application/json")
            .apply { if (key.isNotEmpty()) header("Authorization", "Bearer $key") }
            .build()
        val call = http.newCall(request)
        return try {
            call.await().use { response ->
                if (!response.isSuccessful) {
                    throw LlmException.Http(response.code, response.peekBody(BODY_PEEK).string())
                }
                response.body?.string().orEmpty()
            }
        } catch (e: LlmException) {
            throw e
        } catch (e: SocketTimeoutException) {
            throw LlmException.Timeout(e)
        } catch (e: InterruptedIOException) {
            throw LlmException.Timeout(e)
        } catch (e: IOException) {
            throw LlmException.Network(e)
        }
    }

    internal data class ModeEntry(val category: ModelCategory)

    companion object {
        const val DEFAULT_TIMEOUT_MS = 10_000L
        private const val MODELS = "models"
        private const val MODEL_GROUP_INFO = "model_group/info"
        private const val MODEL_INFO = "model/info"
        private const val BODY_PEEK = 2_048L

        private val json = Json { ignoreUnknownKeys = true; isLenient = true }

        internal fun parseModelIds(body: String): List<String> {
            val root = runCatching { json.parseToJsonElement(body) }.getOrNull() as? JsonObject
                ?: throw LlmException.Protocol("Resposta de /v1/models fora do formato")
            val data = root["data"] as? JsonArray ?: throw LlmException.Protocol("Resposta de /v1/models sem data")
            return data.mapNotNull { (it as? JsonObject)?.string("id")?.trim()?.takeIf(String::isNotEmpty) }.distinct()
        }

        internal fun parseModelGroupInfo(body: String): Map<String, ModeEntry>? = parseEntries(body) { entry ->
            entry.string("model_group")?.let { it to modeOf(entry["mode"]) }
        }

        internal fun parseModelInfo(body: String): Map<String, ModeEntry>? = parseEntries(body) { entry ->
            val info = entry["model_info"] as? JsonObject
            entry.string("model_name")?.let { it to modeOf(info?.get("mode")) }
        }

        private fun parseEntries(body: String, read: (JsonObject) -> Pair<String, ModelCategory>?): Map<String, ModeEntry>? {
            val root = runCatching { json.parseToJsonElement(body) }.getOrNull() as? JsonObject ?: return null
            val data = root["data"] as? JsonArray ?: return null
            val out = LinkedHashMap<String, ModeEntry>()
            for (item in data) {
                val (name, category) = (item as? JsonObject)?.let(read) ?: continue
                // Vários deployments num grupo: o primeiro com tipo diferente de conversa decide.
                val current = out[name]
                if (current == null || current.category == ModelCategory.CHAT) out[name] = ModeEntry(category)
            }
            return out
        }

        /** `mode` do LiteLLM → categoria; ausente/null é conversa (padrão do LiteLLM). */
        internal fun modeOf(element: JsonElement?): ModelCategory {
            val mode = (element as? JsonPrimitive)?.takeUnless { it is JsonNull }?.contentOrNull?.trim()?.lowercase()
            return when (mode) {
                null, "", "chat", "completion", "responses" -> ModelCategory.CHAT
                "audio_speech" -> ModelCategory.TTS
                "audio_transcription" -> ModelCategory.STT
                else -> ModelCategory.OTHER
            }
        }

        /** Heurística pelo nome, quando o servidor não informa o tipo. */
        fun guessCategory(id: String): ModelCategory? {
            val name = id.lowercase()
            return when {
                listOf("tts", "speech").any { it in name } -> ModelCategory.TTS
                listOf("transcribe", "whisper", "stt").any { it in name } -> ModelCategory.STT
                listOf("embed", "rerank", "image", "dall-e").any { it in name } -> ModelCategory.OTHER
                else -> null
            }
        }

        private fun JsonObject.string(key: String): String? = (this[key] as? JsonPrimitive)?.takeUnless { it is JsonNull }?.contentOrNull
    }
}

/**
 * Filtro do seletor: [category] null mostra tudo; com categoria, ficam os dela e os sem tipo
 * ("sem tipo informado"). [query] filtra por trecho do nome, sem diferenciar maiúsculas.
 */
fun filterModels(models: List<ServerModel>, category: ModelCategory?, query: String): List<ServerModel> {
    val q = query.trim()
    return models.filter { model ->
        (category == null || model.category == null || model.category == category) &&
            (q.isEmpty() || model.id.contains(q, ignoreCase = true))
    }
}

/**
 * Chave do cache em memória do seletor: URL base normalizada + hash local da chave. A chave nunca
 * entra no valor (só 16 hex do SHA-256), e nada disso é persistido nem enviado.
 */
object ModelCacheKey {
    fun of(baseUrl: String, apiKey: String?): String {
        val base = baseUrl.trim().trimEnd('/').let { url ->
            val sep = url.indexOf("://")
            if (sep < 0) {
                url.lowercase()
            } else {
                val rest = url.substring(sep + 3)
                val slash = rest.indexOf('/').let { if (it < 0) rest.length else it }
                url.substring(0, sep).lowercase() + "://" + rest.substring(0, slash).lowercase() + rest.substring(slash)
            }
        }.removeSuffix("/v1")
        val key = apiKey?.trim().orEmpty()
        val hash = if (key.isEmpty()) "" else sha256(key).take(16)
        return "$base#$hash"
    }

    private fun sha256(value: String): String =
        MessageDigest.getInstance("SHA-256").digest(value.toByteArray()).joinToString("") { "%02x".format(it) }
}

private suspend fun Call.await(): Response = suspendCancellableCoroutine { cont ->
    cont.invokeOnCancellation { cancel() }
    enqueue(
        object : Callback {
            override fun onResponse(call: Call, response: Response) = cont.resume(response)
            override fun onFailure(call: Call, e: IOException) {
                if (cont.isActive) cont.resumeWithException(e)
            }
        },
    )
}
