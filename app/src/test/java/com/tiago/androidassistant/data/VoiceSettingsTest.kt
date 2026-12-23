package com.tiago.androidassistant.data

import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import com.tiago.androidassistant.net.CleartextPolicy
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertFalse
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.async
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class VoiceSettingsTest {
    @get:Rule
    val tempFolder = TemporaryFolder()

    private val scope = CoroutineScope(Dispatchers.IO + SupervisorJob())

    @After
    fun tearDown() = scope.cancel()

    private object PlainSecretStore : SecretStore {
        override fun encrypt(plaintext: String) = "enc:$plaintext"
        override fun decrypt(ciphertext: String) = ciphertext.removePrefix("enc:")
    }

    private fun repository() = SettingsRepository(
        PreferenceDataStoreFactory.create(scope = scope, produceFile = { File(tempFolder.root, "s.preferences_pb") }),
        PlainSecretStore,
    )

    private val litellm = AppSettings(
        baseUrl = "https://litellm.example/v1",
        model = "chat",
        apiKey = "sk-x",
        voice = VoiceSettings(engine = TtsEngine.LITELLM),
    )

    @Test
    fun `defaults keep the on-device voice`() = runBlocking {
        val repo = repository()
        val voice = repo.read().voice
        assertEquals(TtsEngine.ANDROID, voice.engine)
        assertEquals("openai/gpt-4o-mini-tts", voice.model)
        assertEquals(VoicePresets.DEFAULT.voice, voice.voice)
        assertEquals(VoicePresets.DEFAULT.instructions, voice.instructions)
        assertNull(repo.read().remoteTtsConfig())
    }

    @Test
    fun `persists voice preferences without touching llm settings`() = runBlocking {
        val repo = repository()
        repo.save(baseUrl = "https://h:4000", model = "chat", systemPrompt = "", apiKey = "sk-1")
        repo.saveVoice(VoiceSettings(TtsEngine.LITELLM, " tts-alias ", " sage ", " fale devagar "))

        val loaded = repo.read()
        assertEquals(VoiceSettings(TtsEngine.LITELLM, "tts-alias", "sage", "fale devagar"), loaded.voice)
        assertEquals("chat", loaded.model)
        assertEquals("sk-1", loaded.apiKey)

        repo.save(baseUrl = "https://h:4000", model = "chat2", systemPrompt = "")
        assertEquals("sage", repo.read().voice.voice)
    }

    @Test
    fun `remote config only when litellm engine and valid url, reusing llm url and key`() {
        val config = litellm.remoteTtsConfig()
        assertNotNull(config)
        config!!
        assertEquals("https://litellm.example/v1", config.baseUrl)
        assertEquals("openai/gpt-4o-mini-tts", config.model)
        assertEquals("marin", config.voice)
        assertEquals("sk-x", config.apiKey)

        assertNull(litellm.copy(voice = litellm.voice.copy(engine = TtsEngine.ANDROID)).remoteTtsConfig())
        assertNull(litellm.copy(baseUrl = "").remoteTtsConfig())
        assertNull(litellm.copy(baseUrl = "ftp://x").remoteTtsConfig())
        assertNull("release recusa http://", litellm.copy(baseUrl = "http://h:4000").remoteTtsConfig())
        assertNotNull(litellm.copy(baseUrl = "http://h:4000").remoteTtsConfig(CleartextPolicy.AllowCleartext))
        assertNull(litellm.copy(voice = litellm.voice.copy(voice = " ")).remoteTtsConfig())
        assertNull(litellm.copy(voice = litellm.voice.copy(model = "")).remoteTtsConfig())
        assertNull(litellm.copy(apiKey = "").remoteTtsConfig()!!.apiKey)
    }

    @Test
    fun `presets match exactly and unknown engine keys fall back to android`() {
        VoicePresets.ALL.forEach { assertEquals(it, VoicePresets.match(it.voice, " ${it.instructions} ")) }
        assertNull(VoicePresets.match("marin", "outra coisa"))
        assertEquals(3, VoicePresets.ALL.map { it.id }.toSet().size)
        VoicePresets.ALL.forEach { assert(it.voice in VoicePresets.OPENAI_VOICES) }
        assertEquals(TtsEngine.ANDROID, TtsEngine.fromKey("???"))
        assertEquals(TtsEngine.ANDROID, TtsEngine.fromKey(null))
        assertEquals(TtsEngine.LITELLM, TtsEngine.fromKey("LITELLM"))
    }

    @Test
    fun `awaitFirstSettings returns the current value, waits for the first read and times out`() = runTest {
        val loaded = litellm
        assertEquals(loaded, awaitFirstSettings(MutableStateFlow(loaded), 1_000))

        val flow = MutableStateFlow<AppSettings?>(null)
        val waiting = async { awaitFirstSettings(flow, 2_000) }
        advanceTimeBy(500)
        assertFalse(waiting.isCompleted)
        flow.value = loaded
        assertEquals(loaded, waiting.await())

        assertNull(awaitFirstSettings(MutableStateFlow(null), 2_000))
    }
}
