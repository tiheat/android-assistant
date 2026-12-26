package com.tiago.androidassistant.llm

import com.tiago.androidassistant.net.CleartextPolicy
import kotlinx.coroutines.runBlocking
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Before
import org.junit.Test

class ModelCatalogTest {

    private lateinit var server: MockWebServer
    private val client = LiteLlmModelCatalogClient(cleartextPolicy = CleartextPolicy.AllowCleartext, timeoutMs = 2_000)

    private val modelsBody = """{"data":[{"id":"medio"},{"id":"leve"},{"id":"openai/gpt-4o-mini-tts"},{"id":"openai/gpt-transcribe"},{"id":"medio"},{"id":"embed-3"}]}"""

    @Before
    fun setUp() {
        server = MockWebServer()
        server.start()
    }

    @After
    fun tearDown() = server.shutdown()

    private fun base() = "http://${server.hostName}:${server.port}"

    private fun route(vararg routes: Pair<String, MockResponse>) {
        val map = routes.toMap()
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse =
                map[request.path] ?: MockResponse().setResponseCode(404)
        }
    }

    private fun ok(body: String) = MockResponse().setResponseCode(200).setBody(body)

    @Test
    fun `lista de v1 models com tipo do model_group info`() = runBlocking {
        route(
            "/v1/models" to ok(modelsBody),
            "/model_group/info" to ok(
                """{"data":[{"model_group":"medio","mode":"chat"},{"model_group":"leve"},
                  {"model_group":"openai/gpt-4o-mini-tts","mode":"audio_speech"},
                  {"model_group":"openai/gpt-transcribe","mode":"audio_transcription"},
                  {"model_group":"embed-3","mode":"embedding"}]}""",
            ),
        )
        val result = client.list(LlmConfig(base(), model = "", apiKey = "sk-test"))
        assertTrue(result.typed)
        assertEquals(listOf("medio", "leve", "openai/gpt-4o-mini-tts", "openai/gpt-transcribe", "embed-3"), result.models.map { it.id })
        assertEquals(
            listOf(ModelCategory.CHAT, ModelCategory.CHAT, ModelCategory.TTS, ModelCategory.STT, ModelCategory.OTHER),
            result.models.map { it.category },
        )
        assertFalse(result.models.any { it.categoryGuessed })
        val first = server.takeRequest()
        assertEquals("/v1/models", first.path)
        assertEquals("Bearer sk-test", first.getHeader("Authorization"))
    }

    @Test
    fun `base com v1 nao duplica o sufixo e o enriquecimento fica na raiz`() = runBlocking {
        route("/v1/models" to ok("""{"data":[{"id":"medio"}]}"""), "/model_group/info" to ok("""{"data":[{"model_group":"medio","mode":"chat"}]}"""))
        val result = client.list(LlmConfig("${base()}/v1/", model = ""))
        assertEquals(listOf("medio"), result.models.map { it.id })
        assertEquals("/v1/models", server.takeRequest().path)
        assertEquals("/model_group/info", server.takeRequest().path)
    }

    @Test
    fun `sem chave nao envia Authorization`() = runBlocking {
        route("/v1/models" to ok("""{"data":[]}"""))
        client.list(LlmConfig(base(), model = "", apiKey = null))
        assertEquals(null, server.takeRequest().getHeader("Authorization"))
    }

    @Test
    fun `reserva no model info quando model_group info falha`() = runBlocking {
        route(
            "/v1/models" to ok("""{"data":[{"id":"medio"},{"id":"voz"}]}"""),
            "/model_group/info" to MockResponse().setResponseCode(403),
            "/model/info" to ok("""{"data":[{"model_name":"medio","model_info":{"mode":null}},{"model_name":"voz","model_info":{"mode":"audio_speech"}}]}"""),
        )
        val result = client.list(LlmConfig(base(), model = ""))
        assertTrue(result.typed)
        assertEquals(listOf(ModelCategory.CHAT, ModelCategory.TTS), result.models.map { it.category })
    }

    @Test
    fun `enriquecimento negado vira lista sem tipo com heuristica`() = runBlocking {
        route(
            "/v1/models" to ok(modelsBody),
            "/model_group/info" to MockResponse().setResponseCode(403),
            "/model/info" to MockResponse().setResponseCode(403),
        )
        val result = client.list(LlmConfig(base(), model = ""))
        assertFalse(result.typed)
        val byId = result.models.associateBy { it.id }
        assertEquals(null, byId.getValue("medio").category)
        assertFalse(byId.getValue("medio").categoryGuessed)
        assertEquals(ModelCategory.TTS, byId.getValue("openai/gpt-4o-mini-tts").category)
        assertTrue(byId.getValue("openai/gpt-4o-mini-tts").categoryGuessed)
        assertEquals(ModelCategory.STT, byId.getValue("openai/gpt-transcribe").category)
        assertEquals(ModelCategory.OTHER, byId.getValue("embed-3").category)
    }

    @Test
    fun `id fora do enriquecimento usa a heuristica`() = runBlocking {
        route(
            "/v1/models" to ok("""{"data":[{"id":"medio"},{"id":"whisper-1"}]}"""),
            "/model_group/info" to ok("""{"data":[{"model_group":"medio","mode":"chat"}]}"""),
        )
        val result = client.list(LlmConfig(base(), model = ""))
        assertEquals(ServerModel("whisper-1", ModelCategory.STT, categoryGuessed = true), result.models[1])
    }

    @Test
    fun `401 na lista vira LlmException Http`() = runBlocking {
        route("/v1/models" to MockResponse().setResponseCode(401).setBody("""{"error":"bad key"}"""))
        try {
            client.list(LlmConfig(base(), model = "", apiKey = "x"))
            fail("esperava erro")
        } catch (e: LlmException.Http) {
            assertEquals(401, e.status)
            assertFalse("a mensagem não traz o corpo", e.message.orEmpty().contains("bad key"))
        }
    }

    @Test
    fun `corpo fora do formato vira Protocol`() = runBlocking {
        route("/v1/models" to ok("<html>"))
        try {
            client.list(LlmConfig(base(), model = ""))
            fail("esperava erro")
        } catch (_: LlmException.Protocol) {
        }
    }

    @Test
    fun `http recusado com HttpsOnly sem chamar o servidor`() = runBlocking {
        val strict = LiteLlmModelCatalogClient(cleartextPolicy = CleartextPolicy.HttpsOnly)
        try {
            strict.list(LlmConfig(base(), model = ""))
            fail("esperava erro")
        } catch (_: LlmException.Protocol) {
        }
        assertEquals(0, server.requestCount)
    }

    @Test
    fun `filtro por categoria mantem os sem tipo e busca por trecho`() {
        val models = listOf(
            ServerModel("medio", ModelCategory.CHAT),
            ServerModel("Leve", null),
            ServerModel("tts-1", ModelCategory.TTS),
            ServerModel("whisper", ModelCategory.STT),
        )
        assertEquals(listOf("medio", "Leve"), filterModels(models, ModelCategory.CHAT, "").map { it.id })
        assertEquals(listOf("Leve", "tts-1"), filterModels(models, ModelCategory.TTS, "").map { it.id })
        assertEquals(listOf("Leve"), filterModels(models, ModelCategory.CHAT, " le ").map { it.id })
        assertEquals(4, filterModels(models, null, "").size)
        assertEquals(listOf("whisper"), filterModels(models, null, "WHIS").map { it.id })
    }

    @Test
    fun `chave do cache nao contem a chave e muda com URL e chave`() {
        val a = ModelCacheKey.of("https://LiteLLM.casa.lan/", "sk-secreta")
        assertFalse(a.contains("sk-secreta"))
        assertEquals(a, ModelCacheKey.of("https://litellm.casa.lan", "sk-secreta"))
        assertEquals(a, ModelCacheKey.of("https://litellm.casa.lan/v1", " sk-secreta "))
        assertNotEquals(a, ModelCacheKey.of("https://litellm.casa.lan", "sk-outra"))
        assertNotEquals(a, ModelCacheKey.of("https://outro.lan", "sk-secreta"))
        assertTrue(ModelCacheKey.of("https://litellm.casa.lan", null).endsWith("#"))
    }
}
