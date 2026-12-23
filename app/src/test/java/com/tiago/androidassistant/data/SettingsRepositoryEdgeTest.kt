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

class SettingsRepositoryEdgeTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    private val scope = CoroutineScope(Dispatchers.IO + SupervisorJob())

    private class RecordingSecretStore : SecretStore {
        val encryptedInputs = mutableListOf<String>()

        override fun encrypt(plaintext: String): String {
            encryptedInputs += plaintext
            return PREFIX + Base64.getEncoder().encodeToString(plaintext.reversed().toByteArray())
        }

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
        store: SecretStore = RecordingSecretStore(),
    ): Pair<DataStore<Preferences>, SettingsRepository> {
        val dataStore = PreferenceDataStoreFactory.create(scope = scope, produceFile = { file })
        return dataStore to SettingsRepository(dataStore, store)
    }

    @After
    fun tearDown() = runBlocking {
        scope.coroutineContext.job.cancelAndJoin()
    }

    @Test
    fun `trima api key e system prompt antes de cifrar e salvar`() = runBlocking {
        val store = RecordingSecretStore()
        val file = File(tempFolder.root, "trim.preferences_pb")
        val (_, repository) = newRepository(file, store)

        repository.save(
            baseUrl = " https://host/v1/ ",
            model = " gpt-4 ",
            systemPrompt = "  Responda em tópicos.  ",
            apiKey = "  sk-com-espacos  ",
        )

        assertEquals(listOf("sk-com-espacos"), store.encryptedInputs)
        val loaded = repository.read()
        assertEquals("https://host/v1/", loaded.baseUrl)
        assertEquals("gpt-4", loaded.model)
        assertEquals("Responda em tópicos.", loaded.systemPrompt)
        assertEquals("sk-com-espacos", loaded.apiKey)
        assertTrue(loaded.isConfigured)
    }

    @Test
    fun `api key so com espacos remove a chave salva`() = runBlocking {
        val store = RecordingSecretStore()
        val file = File(tempFolder.root, "blank-key.preferences_pb")
        val (_, repository) = newRepository(file, store)

        repository.save("https://host", "m", "", apiKey = "sk-1")
        repository.save("https://host", "m", "", apiKey = "   ")

        assertFalse(repository.read().hasApiKey)
        assertEquals(listOf("sk-1"), store.encryptedInputs)
    }

    @Test
    fun `api key nula nao re-cifra e preserva a anterior`() = runBlocking {
        val store = RecordingSecretStore()
        val file = File(tempFolder.root, "keep-key.preferences_pb")
        val (_, repository) = newRepository(file, store)

        repository.save("https://host", "m", "", apiKey = "sk-1")
        repository.save("https://host", "m2", "novo prompt", apiKey = null)

        assertEquals(listOf("sk-1"), store.encryptedInputs)
        val loaded = repository.read()
        assertEquals("sk-1", loaded.apiKey)
        assertEquals("m2", loaded.model)
        assertEquals("novo prompt", loaded.systemPrompt)
    }

    @Test
    fun `blob corrompido no arquivo vira chave vazia sem derrubar`() = runBlocking {
        val store = object : SecretStore {
            override fun encrypt(plaintext: String): String = "nao-e-blob-valido"
            override fun decrypt(ciphertext: String): String? = null
        }
        val file = File(tempFolder.root, "corrupt-edge.preferences_pb")
        val (_, repository) = newRepository(file, store)
        repository.save("https://host", "m", "", apiKey = "sk-1")

        val loaded = repository.read()
        assertFalse(loaded.hasApiKey)
        assertNull(loaded.apiKey.ifEmpty { null })
    }
}
