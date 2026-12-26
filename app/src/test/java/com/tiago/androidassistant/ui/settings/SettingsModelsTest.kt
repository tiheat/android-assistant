package com.tiago.androidassistant.ui.settings

import com.tiago.androidassistant.R
import com.tiago.androidassistant.data.ListeningMode
import com.tiago.androidassistant.data.SettingsFieldError
import com.tiago.androidassistant.llm.LlmException
import com.tiago.androidassistant.net.CleartextPolicy
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.IOException

/** Regras puras do hub e da área de resultado (docs/design/configuracoes.md §3 e §5.1). */
class SettingsModelsTest {

    @Test
    fun `paginas sobem para o pai e perfis salva com o agente`() {
        assertEquals(SettingsPage.AGENT, SettingsPage.PROFILES.parent)
        assertEquals(SettingsPage.AGENT, SettingsPage.PROFILES.owner)
        assertEquals(SettingsPage.HUB, SettingsPage.SYSTEM.parent)
        assertTrue(SettingsPage.PROFILES.savable)
        assertFalse(SettingsPage.SYSTEM.savable)
        assertFalse(SettingsPage.APPEARANCE.savable)
        assertEquals(SettingsPage.CONNECTION, SettingsPage.fromKey("connection"))
        assertEquals(SettingsPage.HUB, SettingsPage.fromKey(null))
        assertEquals(SettingsPage.HUB, SettingsPage.fromKey("x"))
    }

    @Test
    fun `campos de modelo tem a categoria do pre-filtro`() {
        assertEquals(com.tiago.androidassistant.llm.ModelCategory.TTS, ModelField.TTS.category)
        assertEquals(com.tiago.androidassistant.llm.ModelCategory.STT, ModelField.STT.category)
        assertEquals(com.tiago.androidassistant.llm.ModelCategory.CHAT, ModelField.PROFILE_LOCKED.category)
        assertEquals(SettingsPage.AGENT, ModelField.PROFILE_UNLOCKED.page)
    }

    @Test
    fun `erros viram os resumos curtos da tabela`() {
        fun summary(e: Throwable, stt: Boolean = false) = SettingsResults.failure(e, localNetworkBlocked = false, transcription = stt).summary
        assertEquals(R.string.settings_result_key_refused, summary(LlmException.Http(401, "")))
        assertEquals(R.string.settings_result_key_refused, summary(LlmException.Http(403, "")))
        assertEquals(R.string.settings_result_model_not_found, summary(LlmException.Http(404, "")))
        assertEquals(R.string.settings_result_stt_not_found, summary(LlmException.Http(404, ""), stt = true))
        assertEquals(R.string.settings_result_rate_limit, summary(LlmException.Http(429, "")))
        assertEquals(R.string.settings_result_budget, summary(LlmException.Http(422, """{"type":"budget_exceeded"}""")))
        assertEquals(R.string.settings_result_server_error, summary(LlmException.Http(502, "")))
        assertEquals(R.string.settings_result_timeout, summary(LlmException.Timeout()))
        assertEquals(R.string.settings_result_network, summary(LlmException.Network(IOException())))
        assertEquals(R.string.settings_result_protocol, summary(LlmException.Protocol("x")))
        val other = SettingsResults.failure(LlmException.Http(418, ""), localNetworkBlocked = false)
        assertEquals(R.string.settings_result_http_other, other.summary)
        assertEquals(418, other.summaryArg)
        assertEquals("LlmException.Http", other.errorType)
        assertEquals(418, other.status)
    }

    @Test
    fun `rede local negada so troca falha de rede ou tempo`() {
        val blocked = SettingsResults.failure(LlmException.Timeout(), localNetworkBlocked = true)
        assertEquals(R.string.settings_result_local_network, blocked.summary)
        assertTrue(blocked.localNetwork)
        assertEquals(R.string.settings_result_key_refused, SettingsResults.failure(LlmException.Http(401, ""), localNetworkBlocked = true).summary)
    }

    @Test
    fun `validacao tem resumo por campo`() {
        assertEquals(R.string.settings_result_fix_url_https, SettingsResults.validationSummary(SettingsFieldError.CLEARTEXT_NOT_ALLOWED, null))
        assertEquals(R.string.settings_result_fix_url, SettingsResults.validationSummary(SettingsFieldError.INVALID_URL, SettingsFieldError.REQUIRED))
        assertEquals(R.string.settings_result_fix_model, SettingsResults.validationSummary(null, SettingsFieldError.REQUIRED))
        assertNull(SettingsResults.validationSummary(null, null))
    }

    @Test
    fun `endereco nos detalhes e host e rota sem esquema nem credencial`() {
        assertEquals("litellm.casa.lan/v1/chat/completions", SettingsResults.endpoint("https://litellm.casa.lan/", "chat/completions", CleartextPolicy.HttpsOnly))
        assertEquals("llm:4000/v1/models", SettingsResults.endpoint("http://user:senha@llm:4000/v1", "models", CleartextPolicy.AllowCleartext))
        assertNull("http recusado em release", SettingsResults.endpoint("http://llm", "models", CleartextPolicy.HttpsOnly))
        assertEquals("a: 1\nc: 3", SettingsResults.details(listOf("a" to "1", "b" to null, "c" to "3", "d" to " ")))
    }

    @Test
    fun `status da conexao e avisos do sistema`() {
        assertEquals(ConnectionStatus.EMPTY, HubStatus.connection("", CleartextPolicy.HttpsOnly))
        assertEquals(ConnectionStatus.INVALID, HubStatus.connection("http://x", CleartextPolicy.HttpsOnly))
        assertEquals(ConnectionStatus.OK, HubStatus.connection("https://x", CleartextPolicy.HttpsOnly))
        assertEquals("litellm.casa.lan", HubStatus.host("https://litellm.casa.lan/v1"))
        assertEquals(
            listOf(SystemWarning.BATTERY),
            HubStatus.systemWarnings(ListeningMode.ALWAYS, ignoringBattery = false, roleSupported = true, isDefaultAssistant = true, fullScreenBlocked = true),
        )
        assertEquals(
            "bateria só conta no modo Sempre",
            emptyList<SystemWarning>(),
            HubStatus.systemWarnings(ListeningMode.APP_OPEN, ignoringBattery = false, roleSupported = true, isDefaultAssistant = true, fullScreenBlocked = false),
        )
        assertEquals(
            listOf(SystemWarning.ROLE, SystemWarning.FULL_SCREEN),
            HubStatus.systemWarnings(ListeningMode.OFF, ignoringBattery = true, roleSupported = true, isDefaultAssistant = false, fullScreenBlocked = true),
        )
        assertEquals(
            "Android 11: sem aviso de assistente padrão",
            listOf(SystemWarning.FULL_SCREEN),
            HubStatus.systemWarnings(ListeningMode.OFF, ignoringBattery = true, roleSupported = false, isDefaultAssistant = false, fullScreenBlocked = true),
        )
    }
}
