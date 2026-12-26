package com.tiago.androidassistant.data

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.datastore.preferences.core.Preferences
import com.tiago.androidassistant.net.CleartextPolicy
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.job
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.flow.first
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import com.tiago.androidassistant.ui.designsystem.AppearanceMode
import com.tiago.androidassistant.ui.designsystem.AppearanceSettings
import com.tiago.androidassistant.ui.designsystem.LumeThemeId
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.util.Base64

class SettingsRepositoryTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    private val scope = CoroutineScope(Dispatchers.IO + SupervisorJob())

    private class FakeSecretStore : SecretStore {
        override fun encrypt(plaintext: String): String =
            PREFIX + Base64.getEncoder().encodeToString(plaintext.reversed().toByteArray())

        override fun decrypt(ciphertext: String): String? {
            if (!ciphertext.startsWith(PREFIX)) return null
            val encoded = ciphertext.removePrefix(PREFIX)
            return Base64.getDecoder().decode(encoded).reversedArray().toString(Charsets.UTF_8)
        }

        companion object {
            private const val PREFIX = "enc:"
        }
    }

    private fun newRepository(
        file: File,
        cleartextPolicy: CleartextPolicy = CleartextPolicy.AllowCleartext,
    ): Pair<DataStore<Preferences>, SettingsRepository> {
        val dataStore = PreferenceDataStoreFactory.create(
            scope = scope,
            produceFile = { file },
        )
        return dataStore to SettingsRepository(
            dataStore,
            FakeSecretStore(),
            cleartextPolicy = cleartextPolicy,
        )
    }

    @After
    fun tearDown() = runBlocking {
        scope.coroutineContext.job.cancelAndJoin()
    }

    @Test
    fun `persists settings and api key encrypted`() = runBlocking {
        val file = File(tempFolder.root, "settings.preferences_pb")
        val (_, repository) = newRepository(file)

        repository.save(
            baseUrl = " http://127.0.0.1:4000/v1 ",
            model = " gpt-test ",
            systemPrompt = " Seja direto ",
            apiKey = "sk-secret-123",
        )

        val loaded = repository.read()
        assertEquals("http://127.0.0.1:4000/v1", loaded.baseUrl)
        assertEquals("gpt-test", loaded.model)
        assertEquals("Seja direto", loaded.systemPrompt)
        assertEquals("sk-secret-123", loaded.apiKey)
        assertTrue(loaded.hasApiKey)
        assertTrue(loaded.isConfigured)

        val rawBytes = file.readBytes()
        val rawText = String(rawBytes, Charsets.ISO_8859_1)
        assertFalse("API key não pode aparecer em texto puro", rawText.contains("sk-secret-123"))
        assertTrue(rawText.contains("http://127.0.0.1:4000/v1"))
    }

    @Test
    fun `null api key keeps previous key and blank removes it`() = runBlocking {
        val file = File(tempFolder.root, "settings.preferences_pb")
        val (_, repository) = newRepository(file)

        repository.save("http://host", "m", "", apiKey = "sk-1")
        repository.save("http://host", "m2", "sp", apiKey = null)
        var loaded = repository.read()
        assertEquals("sk-1", loaded.apiKey)
        assertEquals("m2", loaded.model)
        assertEquals("sp", loaded.systemPrompt)

        repository.save("http://host", "m2", "sp", apiKey = "")
        loaded = repository.read()
        assertEquals("", loaded.apiKey)
        assertFalse(loaded.hasApiKey)

        repository.save("http://host", "m2", "sp", apiKey = "sk-2")
        repository.clearApiKey()
        loaded = repository.read()
        assertFalse(loaded.hasApiKey)
    }

    @Test
    fun `defaults are empty`() = runBlocking {
        val file = File(tempFolder.root, "empty.preferences_pb")
        val (_, repository) = newRepository(file)
        val loaded = repository.read()
        assertEquals(AppSettings(), loaded)
        assertFalse(loaded.isConfigured)
        assertFalse(loaded.hasApiKey)
    }

    @Test
    fun `decrypt failure yields empty key instead of crashing`() = runBlocking {
        val file = File(tempFolder.root, "corrupt.preferences_pb")
        val brokenStore = object : SecretStore {
            override fun encrypt(plaintext: String): String = "not-a-valid-blob"
            override fun decrypt(ciphertext: String): String? = null
        }
        val dataStore = PreferenceDataStoreFactory.create(scope = scope, produceFile = { file })
        val repository = SettingsRepository(dataStore, brokenStore)
        repository.save("https://host", "m", "", apiKey = "sk-1")
        val loaded = repository.read()
        assertEquals("https://host", loaded.baseUrl)
        assertEquals("", loaded.apiKey)
    }

    @Test
    fun `validates base url and model`() {
        assertNull(SettingsValidator.validateBaseUrl("https://host/v1/"))
        assertNull(SettingsValidator.validateBaseUrl("https://host/v1/", CleartextPolicy.AllowCleartext))
        assertEquals(
            SettingsFieldError.CLEARTEXT_NOT_ALLOWED,
            SettingsValidator.validateBaseUrl("http://127.0.0.1:4000"),
        )
        assertNull(
            SettingsValidator.validateBaseUrl(
                "http://127.0.0.1:4000",
                CleartextPolicy.AllowCleartext,
            ),
        )
        assertEquals(SettingsFieldError.REQUIRED, SettingsValidator.validateBaseUrl("  "))
        assertEquals(SettingsFieldError.INVALID_URL, SettingsValidator.validateBaseUrl("host:4000"))
        assertEquals(SettingsFieldError.INVALID_URL, SettingsValidator.validateBaseUrl("ftp://host"))
        assertEquals(SettingsFieldError.INVALID_URL, SettingsValidator.validateBaseUrl("https://host?x=1"))
        assertEquals(SettingsFieldError.INVALID_URL, SettingsValidator.validateBaseUrl("https://host/#frag"))
        assertEquals(
            SettingsFieldError.INVALID_URL,
            SettingsValidator.validateBaseUrl("https://host/v1?x=1", CleartextPolicy.AllowCleartext),
        )
        assertTrue(SettingsValidator.isCleartext("http://127.0.0.1:4000"))
        assertFalse(SettingsValidator.isCleartext("https://host/v1/"))
        assertNull(SettingsValidator.validateModel("gpt-test"))
        assertEquals(SettingsFieldError.REQUIRED, SettingsValidator.validateModel("  "))
    }

    @Test
    fun `release rejeita salvar http e debug aceita com aviso`() = runBlocking {
        val releaseFile = File(tempFolder.root, "release.preferences_pb")
        val (_, releaseRepository) = newRepository(releaseFile, CleartextPolicy.HttpsOnly)

        try {
            releaseRepository.save("http://host:4000", "m", "")
            fail("deveria rejeitar http em release")
        } catch (e: IllegalArgumentException) {
            assertTrue(e.message!!.contains("https://"))
        }
        assertFalse(File(tempFolder.root, "release.preferences_pb").exists())

        releaseRepository.save("https://host:4000", "m", "")
        assertEquals("https://host:4000", releaseRepository.read().baseUrl)

        val debugFile = File(tempFolder.root, "debug.preferences_pb")
        val (_, debugRepository) = newRepository(debugFile, CleartextPolicy.AllowCleartext)
        debugRepository.save("http://127.0.0.1:4000", "m", "")
        assertEquals("http://127.0.0.1:4000", debugRepository.read().baseUrl)
    }

    @Test
    fun `escuta sempre ligada persiste sem mexer nas configuracoes do LLM`() = runBlocking {
        val file = File(tempFolder.root, "always.preferences_pb")
        val (_, repository) = newRepository(file)
        repository.save(baseUrl = "http://llm:4000", model = "m", systemPrompt = "sp", apiKey = "segredo")
        assertFalse("desligado por padrão", repository.isAlwaysListening())

        repository.setAlwaysListening(true)
        assertTrue(repository.isAlwaysListening())
        val after = repository.read()
        assertEquals("http://llm:4000", after.baseUrl)
        assertEquals("segredo", after.apiKey)

        // Salvar o LLM depois não desliga o modo.
        repository.save(baseUrl = "http://outro:4000", model = "m2", systemPrompt = "")
        assertTrue(repository.isAlwaysListening())
        repository.setAlwaysListening(false)
        assertFalse(repository.isAlwaysListening())
    }

    @Test
    fun `modo de escuta em tres opcoes mantem a chave do sempre ligado`() = runBlocking {
        val file = File(tempFolder.root, "mode.preferences_pb")
        val (_, repository) = newRepository(file)
        assertEquals("padrão desligada", ListeningMode.OFF, repository.readListeningMode())

        repository.setListeningMode(ListeningMode.APP_OPEN)
        assertEquals(ListeningMode.APP_OPEN, repository.readListeningMode())
        assertFalse("com o app aberto não restaura no boot", repository.isAlwaysListening())

        repository.setListeningMode(ListeningMode.ALWAYS)
        assertEquals(ListeningMode.ALWAYS, repository.readListeningMode())
        assertTrue("o boot lê a chave antiga", repository.isAlwaysListening())

        // Quem só tinha a chave antiga (versão anterior) continua no Sempre.
        repository.setListeningMode(ListeningMode.OFF)
        repository.setAlwaysListening(true)
        assertEquals(ListeningMode.ALWAYS, repository.readListeningMode())

        repository.setListeningMode(ListeningMode.OFF)
        assertEquals(ListeningMode.OFF, repository.readListeningMode())
        assertFalse(repository.isAlwaysListening())
    }

    @Test
    fun `escuta sempre ligada sobrevive a um novo processo`() = runBlocking {
        val file = File(tempFolder.root, "restart.preferences_pb")
        val first = CoroutineScope(Dispatchers.IO + SupervisorJob())
        try {
            val repo1 = SettingsRepository(
                PreferenceDataStoreFactory.create(scope = first, produceFile = { file }),
                FakeSecretStore(),
            )
            repo1.setAlwaysListening(true)
        } finally {
            // "Processo" morto: o DataStore só libera o arquivo (FileStorage.activeFiles)
            // depois que a cancellation do scope termina de verdade.
            first.coroutineContext.job.cancelAndJoin()
        }

        val second = CoroutineScope(Dispatchers.IO + SupervisorJob())
        try {
            val repo2 = SettingsRepository(
                PreferenceDataStoreFactory.create(scope = second, produceFile = { file }),
                FakeSecretStore(),
            )
            assertTrue("restaurado do disco", repo2.isAlwaysListening())
        } finally {
            second.coroutineContext.job.cancelAndJoin()
        }
    }

    @Test
    fun `aparencia comeca em Creme e Sistema e persiste tema e modo`() = runBlocking {
        val file = File(tempFolder.root, "appearance.preferences_pb")
        val (dataStore, repository) = newRepository(file)
        assertEquals(AppearanceSettings(LumeThemeId.CREME, AppearanceMode.SYSTEM), repository.appearance.first())

        repository.setThemeId(LumeThemeId.MARE)
        repository.setAppearanceMode(AppearanceMode.DARK)
        assertEquals(AppearanceSettings(LumeThemeId.MARE, AppearanceMode.DARK), repository.appearance.first())

        val raw = dataStore.data.first()
        assertEquals("mare", raw[stringPreferencesKey("theme_id")])
        assertEquals("dark", raw[stringPreferencesKey("appearance_mode")])
    }

    @Test
    fun `aparencia com valor desconhecido cai no padrao e nao mexe no LLM`() = runBlocking {
        val file = File(tempFolder.root, "appearance-bad.preferences_pb")
        val (dataStore, repository) = newRepository(file)
        repository.save(baseUrl = "http://h:1", model = "m", systemPrompt = "")
        dataStore.edit {
            it[stringPreferencesKey("theme_id")] = "neon"
            it[stringPreferencesKey("appearance_mode")] = "auto"
        }
        assertEquals(AppearanceSettings(), repository.appearance.first())
        repository.setThemeId(LumeThemeId.FLORESTA)
        assertEquals("m", repository.read().model)
    }

    @Test
    fun `transcricao padrao no aparelho com gpt-transcribe e persiste a escolha`() = runBlocking {
        val file = File(tempFolder.root, "stt.preferences_pb")
        val (_, repository) = newRepository(file)
        val initial = repository.read()
        assertEquals(SttMode.ON_DEVICE, initial.sttMode)
        assertEquals("openai/gpt-transcribe", initial.sttModel)
        assertFalse(initial.usesRemoteStt())

        repository.save("https://litellm.local", "chat", "")
        repository.saveTranscription(SttMode.LITELLM, " whisper-1 ")
        val saved = repository.read()
        assertEquals(SttMode.LITELLM, saved.sttMode)
        assertEquals("whisper-1", saved.sttModel)
        assertTrue(saved.usesRemoteStt())

        // Salvar a Conexão não mexe na transcrição; modelo vazio volta ao padrão.
        repository.save("https://litellm.local", "outro", "")
        assertEquals(SttMode.LITELLM, repository.read().sttMode)
        assertEquals("whisper-1", repository.read().sttModel)
        repository.saveTranscription(SttMode.ON_DEVICE, "")
        assertEquals(SttMode.ON_DEVICE, repository.read().sttMode)
        assertEquals("openai/gpt-transcribe", repository.read().sttModel)
        assertEquals("outro", repository.read().model)
    }

    @Test
    fun `LiteLLM sem URL valida nao usa transcricao remota`() {
        assertFalse(AppSettings(baseUrl = "", sttMode = SttMode.LITELLM).usesRemoteStt())
        assertFalse(AppSettings(baseUrl = "nota url", sttMode = SttMode.LITELLM).usesRemoteStt())
        assertFalse(AppSettings(baseUrl = "https://h", sttMode = SttMode.LITELLM, sttModel = " ").usesRemoteStt())
        // Release (padrão) só HTTPS; o debug aceita http:// para LiteLLM local.
        val http = AppSettings(baseUrl = "http://h:4000", sttMode = SttMode.LITELLM)
        assertFalse(http.usesRemoteStt())
        assertTrue(http.usesRemoteStt(CleartextPolicy.AllowCleartext))
        assertEquals(SttMode.ON_DEVICE, SttMode.fromKey("desconhecido"))
    }

    @Test
    fun `agente vem no padrao out-of-the-box e salva sem mexer na conexao`() = runBlocking {
        val (dataStore, repository) = newRepository(File(tempFolder.root, "agent.preferences_pb"))
        repository.save(baseUrl = "https://llm.example", model = "medio", systemPrompt = "", apiKey = "lume-padrao")
        val fresh = repository.read().agent
        assertEquals(AgentSettings(), fresh)
        assertTrue(fresh.enabled)
        assertEquals("leve", fresh.lockedModel)
        assertEquals(listOf("ha"), fresh.mcpServers)
        assertFalse(fresh.separateProfiles)

        assertFalse("escrita bloqueada desligada por padrão", fresh.lockedReversibleWrites)

        repository.saveAgent(fresh.copy(enabled = false, lockedModel = " leve2 ", mcpServers = emptyList(), webSearch = false, lockedReversibleWrites = true))
        val saved = repository.read()
        assertEquals(
            AgentSettings(enabled = false, lockedModel = "leve2", mcpServers = emptyList(), webSearch = false, lockedReversibleWrites = true),
            saved.agent,
        )
        assertEquals("medio", saved.model)
        assertEquals("lume-padrao", saved.apiKey)
        assertTrue("nada exige segunda chave", !saved.agent.lockedProfile.hasApiKey && !saved.agent.unlockedProfile.hasApiKey)
        val prefs = dataStore.data.first().asMap().keys.map { it.name }
        assertFalse(prefs.any { it.startsWith("agent_profile_") && it.endsWith("_key_encrypted") })
    }

    @Test
    fun `perfis separados guardam chaves cifradas e seguem a regra de manter e remover`() = runBlocking {
        val (dataStore, repository) = newRepository(File(tempFolder.root, "profiles.preferences_pb"))
        val agent = AgentSettings(
            separateProfiles = true,
            lockedProfile = AgentProfileSettings("leve", mcpServers = listOf("ha_leitura")),
            unlockedProfile = AgentProfileSettings("medio", mcpServers = listOf("ha", "outro")),
        )
        repository.saveAgent(agent, lockedApiKey = "sk-bloqueado", unlockedApiKey = "sk-desbloqueado")
        val raw = dataStore.data.first().asMap().values.joinToString()
        assertFalse("chave nunca em texto puro", raw.contains("sk-bloqueado") || raw.contains("sk-desbloqueado"))

        val loaded = repository.read().agent
        assertTrue(loaded.separateProfiles)
        assertEquals(AgentProfileSettings("leve", "sk-bloqueado", listOf("ha_leitura")), loaded.lockedProfile)
        assertEquals(AgentProfileSettings("medio", "sk-desbloqueado", listOf("ha", "outro")), loaded.unlockedProfile)

        repository.saveAgent(loaded.copy(lockedProfile = loaded.lockedProfile.copy(model = "leve-b")))
        assertEquals("sk-bloqueado", repository.read().agent.lockedProfile.apiKey)
        repository.saveAgent(loaded, lockedApiKey = "")
        assertEquals("", repository.read().agent.lockedProfile.apiKey)
        repository.clearAgentProfileKey(locked = false)
        assertEquals("", repository.read().agent.unlockedProfile.apiKey)
    }
}
