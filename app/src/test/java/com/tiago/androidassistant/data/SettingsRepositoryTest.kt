package com.tiago.androidassistant.data

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.datastore.preferences.core.Preferences
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.job
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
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

    private fun newRepository(file: File): Pair<DataStore<Preferences>, SettingsRepository> {
        val dataStore = PreferenceDataStoreFactory.create(
            scope = scope,
            produceFile = { file },
        )
        return dataStore to SettingsRepository(dataStore, FakeSecretStore())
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
        repository.save("http://host", "m", "", apiKey = "sk-1")
        val loaded = repository.read()
        assertEquals("http://host", loaded.baseUrl)
        assertEquals("", loaded.apiKey)
    }

    @Test
    fun `validates base url and model`() {
        assertNull(SettingsValidator.validateBaseUrl("http://127.0.0.1:4000"))
        assertNull(SettingsValidator.validateBaseUrl("https://host/v1/"))
        assertEquals(SettingsFieldError.REQUIRED, SettingsValidator.validateBaseUrl("  "))
        assertEquals(SettingsFieldError.INVALID_URL, SettingsValidator.validateBaseUrl("host:4000"))
        assertEquals(SettingsFieldError.INVALID_URL, SettingsValidator.validateBaseUrl("ftp://host"))
        assertNull(SettingsValidator.validateModel("gpt-test"))
        assertEquals(SettingsFieldError.REQUIRED, SettingsValidator.validateModel("  "))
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
}
