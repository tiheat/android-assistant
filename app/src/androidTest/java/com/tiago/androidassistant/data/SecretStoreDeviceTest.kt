package com.tiago.androidassistant.data

import com.tiago.androidassistant.e2e.Full
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.tiago.androidassistant.audio.log
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.job
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.util.Base64

/**
 * Criptografia real no Android Keystore: roundtrip, IV aleatório, blob adulterado e
 * integração com o [SettingsRepository] (a API key nunca aparece em texto puro no disco).
 */
@Full
@RunWith(AndroidJUnit4::class)
class SecretStoreDeviceTest {

    private val store = AndroidKeystoreSecretStore(ALIAS)

    @Test
    fun roundTripIncluiUnicodeVazioETamanhoGrande() {
        val samples = listOf(
            "sk-simples-123",
            "chave com acentuação e 🔐",
            "",
            "a".repeat(4096),
        )
        for (plaintext in samples) {
            val encrypted = store.encrypt(plaintext)
            assertTrue("blob base64 não vazio", encrypted.isNotEmpty())
            if (plaintext.isNotEmpty()) assertFalse(encrypted.contains(plaintext))
            assertEquals(plaintext, store.decrypt(encrypted))
        }
        log("roundtrip do SecretStore com ${samples.size} amostras")
    }

    @Test
    fun ivAleatorioGeraBlobsDiferentesParaOMesmoTexto() {
        val first = store.encrypt("mesmo segredo")
        val second = store.encrypt("mesmo segredo")
        assertNotEquals(first, second)
        assertEquals("mesmo segredo", store.decrypt(first))
        assertEquals("mesmo segredo", store.decrypt(second))
    }

    @Test
    fun blobAdulteradoOuInvalidoRetornaNull() {
        val blob = store.encrypt("segredo")
        val bytes = Base64.getDecoder().decode(blob)
        val tampered = bytes.copyOf()
        tampered[tampered.size - 1] = (tampered[tampered.size - 1].toInt() xor 0x01).toByte()

        assertNull(store.decrypt(String(Base64.getEncoder().encode(tampered))))
        assertNull(store.decrypt(String(Base64.getEncoder().encode(bytes.copyOf(12)))))
        assertNull(store.decrypt("nao-base64"))
        assertNull(store.decrypt(""))
    }

    @Test
    fun chavePersisteEntreInstanciasDoStore() {
        val encrypted = AndroidKeystoreSecretStore(ALIAS).encrypt("persistente")
        val other = AndroidKeystoreSecretStore(ALIAS)
        assertEquals("persistente", other.decrypt(encrypted))
    }

    @Test
    fun settingsRepositoryPersisteApiKeyCifradaNoKeystoreReal() = runBlocking {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val dir = File(context.cacheDir, "secret-store-test-${System.nanoTime()}").apply { mkdirs() }
        val file = File(dir, "settings.preferences_pb")
        val scope = CoroutineScope(Dispatchers.IO + SupervisorJob())
        try {
            val repository = SettingsRepository(
                PreferenceDataStoreFactory.create(scope = scope, produceFile = { file }),
                AndroidKeystoreSecretStore(ALIAS),
            )
            repository.save(
                baseUrl = "https://llm.example/v1",
                model = "modelo-teste",
                systemPrompt = "Prompt de teste",
                apiKey = "sk-segredo-keystore-123",
            )

            val loaded = repository.read()
            assertEquals("https://llm.example/v1", loaded.baseUrl)
            assertEquals("modelo-teste", loaded.model)
            assertEquals("Prompt de teste", loaded.systemPrompt)
            assertEquals("sk-segredo-keystore-123", loaded.apiKey)
            assertTrue(loaded.hasApiKey)
            assertTrue(loaded.isConfigured)

            val raw = String(file.readBytes(), Charsets.ISO_8859_1)
            assertFalse("API key não pode aparecer em texto puro", raw.contains("sk-segredo-keystore-123"))
            assertTrue(raw.contains("https://llm.example/v1"))
            log("SettingsRepository com Keystore real: ${file.length()} bytes")
        } finally {
            withContext(NonCancellable) { scope.coroutineContext.job.cancelAndJoin() }
            dir.deleteRecursively()
        }
    }

    private companion object {
        const val ALIAS = "android_assistant_secret_store_test_key"
    }
}
