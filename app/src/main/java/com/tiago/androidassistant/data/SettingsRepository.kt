package com.tiago.androidassistant.data

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.MutablePreferences
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import com.tiago.androidassistant.net.CleartextPolicy
import kotlinx.coroutines.withContext
import com.tiago.androidassistant.ui.designsystem.AppearanceMode
import com.tiago.androidassistant.ui.designsystem.AppearanceSettings
import com.tiago.androidassistant.ui.designsystem.LumeThemeId
import com.tiago.androidassistant.audio.stt.DEFAULT_REMOTE_STT_MODEL
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull

/**
 * Modo de escuta da palavra de ativação (Configurações › Sistema e permissões, issue #95):
 * - [OFF]: não ouve; o assistente do sistema e o texto continuam funcionando.
 * - [APP_OPEN]: ouve enquanto o Lume está na tela; começa ao abrir e para ao sair do app.
 * - [ALWAYS]: "sempre ligada", com a notificação fixa; volta depois de boot/atualização.
 */
enum class ListeningMode { OFF, APP_OPEN, ALWAYS;

    companion object {
        /** `always_listening` tem prioridade (chave antiga, lida também pelo boot). */
        fun of(always: Boolean, appOpen: Boolean): ListeningMode = when {
            always -> ALWAYS
            appOpen -> APP_OPEN
            else -> OFF
        }
    }
}

/** Preferência do modo de escuta (separada para a UI testar sem DataStore). */
interface ListeningPreference {
    val alwaysListening: Flow<Boolean>
    suspend fun setAlwaysListening(enabled: Boolean)

    /** Modo em 3 opções; [alwaysListening] continua igual a `mode == ALWAYS`. */
    val listeningMode: Flow<ListeningMode>
    suspend fun setListeningMode(mode: ListeningMode)
}

/**
 * Tema e modo de aparência do Lume (chaves `theme_id` e `appearance_mode`), aplicados na hora e
 * lidos também pelo painel do assistente. Separada para a UI testar sem DataStore.
 */
interface AppearancePreference {
    val appearance: Flow<AppearanceSettings>
    suspend fun setThemeId(themeId: LumeThemeId)
    suspend fun setAppearanceMode(mode: AppearanceMode)
}

/** Onde o comando falado é transcrito. */
enum class SttMode(val key: String) {
    /** Whisper tiny no aparelho (padrão: o áudio não sai do celular). */
    ON_DEVICE("on_device"),

    /** LiteLLM (`/v1/audio/transcriptions`, mesma URL/chave do LLM), com o aparelho de reserva. */
    LITELLM("litellm"),
    ;

    companion object {
        fun fromKey(key: String?): SttMode = entries.firstOrNull { it.key == key } ?: ON_DEVICE
    }
}

/** Configurações do app, incluindo a API key já decifrada em memória. */
data class AppSettings(
    val baseUrl: String = "",
    val model: String = "",
    val systemPrompt: String = "",
    val apiKey: String = "",
    val voice: VoiceSettings = VoiceSettings(),
    val sttMode: SttMode = SttMode.ON_DEVICE,
    val sttModel: String = DEFAULT_REMOTE_STT_MODEL,
    val agent: AgentSettings = AgentSettings(),
) {
    val hasApiKey: Boolean get() = apiKey.isNotEmpty()
    val isConfigured: Boolean get() = baseUrl.isNotBlank() && model.isNotBlank()

    /**
     * Transcrição pelo servidor escolhida e utilizável: URL válida sob [policy] (release só
     * HTTPS) e modelo de áudio preenchido.
     */
    fun usesRemoteStt(policy: CleartextPolicy = CleartextPolicy.HttpsOnly): Boolean =
        sttMode == SttMode.LITELLM &&
            SettingsValidator.validateBaseUrl(baseUrl, policy) == null &&
            sttModel.isNotBlank()
}

enum class SettingsFieldError {
    REQUIRED,
    INVALID_URL,
    CLEARTEXT_NOT_ALLOWED,
}

object SettingsValidator {
    fun validateBaseUrl(
        raw: String,
        policy: CleartextPolicy = CleartextPolicy.HttpsOnly,
    ): SettingsFieldError? {
        val value = raw.trim()
        if (value.isEmpty()) return SettingsFieldError.REQUIRED
        val url = value.toHttpUrlOrNull() ?: return SettingsFieldError.INVALID_URL
        if (url.scheme != "http" && url.scheme != "https") return SettingsFieldError.INVALID_URL
        if (url.host.isBlank()) return SettingsFieldError.INVALID_URL
        if (url.encodedQuery != null || url.encodedFragment != null) return SettingsFieldError.INVALID_URL
        if (!policy.allows(url)) return SettingsFieldError.CLEARTEXT_NOT_ALLOWED
        return null
    }

    fun isCleartext(raw: String): Boolean =
        raw.trim().toHttpUrlOrNull()?.scheme == "http"

    fun validateModel(raw: String): SettingsFieldError? =
        if (raw.isBlank()) SettingsFieldError.REQUIRED else null
}

/**
 * Persiste baseUrl/model/systemPrompt no DataStore Preferences e a API key
 * apenas cifrada (blob produzido por [SecretStore]); nunca em texto puro.
 */
class SettingsRepository(
    private val dataStore: DataStore<Preferences>,
    private val secretStore: SecretStore,
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
    private val cleartextPolicy: CleartextPolicy = CleartextPolicy.HttpsOnly,
) : ListeningPreference, AppearancePreference {
    val settings: Flow<AppSettings> = dataStore.data.map { prefs ->
        withContext(ioDispatcher) { prefs.toSettings() }
    }

    suspend fun read(): AppSettings = settings.first()

    /**
     * Modo "escuta sempre ligada": a escuta sobrevive ao fechamento do app e volta depois de
     * reiniciar o aparelho, atualizar o app ou o sistema matar o processo. Chave própria:
     * não mexe nas configurações do LLM.
     */
    override val alwaysListening: Flow<Boolean> = dataStore.data.map { it[Keys.ALWAYS_LISTENING] == true }

    suspend fun isAlwaysListening(): Boolean = alwaysListening.first()

    override suspend fun setAlwaysListening(enabled: Boolean) {
        dataStore.edit { prefs -> prefs[Keys.ALWAYS_LISTENING] = enabled }
    }

    /**
     * Duas chaves: `always_listening` (de antes, lida no boot) e `listen_with_app_open`. Quem só
     * tinha o modo sempre ligada continua em [ListeningMode.ALWAYS]; quem não tinha fica em
     * [ListeningMode.OFF] (antes a escuta sob demanda não era salva).
     */
    override val listeningMode: Flow<ListeningMode> = dataStore.data.map {
        ListeningMode.of(always = it[Keys.ALWAYS_LISTENING] == true, appOpen = it[Keys.LISTEN_WITH_APP_OPEN] == true)
    }

    suspend fun readListeningMode(): ListeningMode = listeningMode.first()

    override suspend fun setListeningMode(mode: ListeningMode) {
        dataStore.edit { prefs ->
            prefs[Keys.ALWAYS_LISTENING] = mode == ListeningMode.ALWAYS
            prefs[Keys.LISTEN_WITH_APP_OPEN] = mode == ListeningMode.APP_OPEN
        }
    }

    /** Padrão Creme + Seguir o sistema; valores desconhecidos caem no padrão. */
    override val appearance: Flow<AppearanceSettings> = dataStore.data.map { prefs ->
        AppearanceSettings(
            themeId = LumeThemeId.fromKey(prefs[Keys.THEME_ID]),
            mode = AppearanceMode.fromKey(prefs[Keys.APPEARANCE_MODE]),
        )
    }

    override suspend fun setThemeId(themeId: LumeThemeId) {
        dataStore.edit { prefs -> prefs[Keys.THEME_ID] = themeId.key }
    }

    override suspend fun setAppearanceMode(mode: AppearanceMode) {
        dataStore.edit { prefs -> prefs[Keys.APPEARANCE_MODE] = mode.key }
    }

    /**
     * Salva as configurações. [apiKey] `null` mantém a chave atual; string
     * vazia remove a chave salva; qualquer outro valor substitui a chave.
     */
    suspend fun save(
        baseUrl: String,
        model: String,
        systemPrompt: String,
        apiKey: String? = null,
    ) {
        if (SettingsValidator.validateBaseUrl(baseUrl, cleartextPolicy) ==
            SettingsFieldError.CLEARTEXT_NOT_ALLOWED
        ) {
            throw IllegalArgumentException(CleartextPolicy.CLEARTEXT_NOT_ALLOWED_MESSAGE)
        }
        val encryptedKey: String? = withContext(ioDispatcher) {
            apiKey?.trim()?.let { key ->
                if (key.isEmpty()) "" else secretStore.encrypt(key)
            }
        }
        dataStore.edit { prefs ->
            prefs[Keys.BASE_URL] = baseUrl.trim()
            prefs[Keys.MODEL] = model.trim()
            prefs[Keys.SYSTEM_PROMPT] = systemPrompt.trim()
            if (encryptedKey != null) {
                if (encryptedKey.isEmpty()) {
                    prefs.remove(Keys.API_KEY_ENCRYPTED)
                } else {
                    prefs[Keys.API_KEY_ENCRYPTED] = encryptedKey
                }
            }
        }
    }

    /** Salva as preferências de voz (motor, modelo, voz e instruções de tom). */
    suspend fun saveVoice(voice: VoiceSettings) {
        dataStore.edit { prefs ->
            prefs[Keys.TTS_ENGINE] = voice.engine.name
            prefs[Keys.TTS_MODEL] = voice.model.trim()
            prefs[Keys.TTS_VOICE] = voice.voice.trim()
            prefs[Keys.TTS_INSTRUCTIONS] = voice.instructions.trim()
        }
    }

    /**
     * Salva onde a fala é transcrita (seção *Transcrição da fala*, separada da Conexão).
     * [model] vazio volta ao padrão ([DEFAULT_REMOTE_STT_MODEL]). Não mexe no LLM.
     */
    suspend fun saveTranscription(mode: SttMode, model: String) {
        dataStore.edit { prefs ->
            prefs[Keys.STT_MODE] = mode.key
            val trimmed = model.trim()
            if (trimmed.isEmpty()) prefs.remove(Keys.STT_MODEL) else prefs[Keys.STT_MODEL] = trimmed
        }
    }

    /**
     * Salva Configurações → Agente (ADR 0024). As chaves dos perfis avançados seguem a regra de
     * [save]: `null` mantém, vazio remove, outro valor substitui (sempre cifradas pelo
     * [SecretStore]). As chaves que estiverem em [agent] são ignoradas aqui.
     */
    suspend fun saveAgent(
        agent: AgentSettings,
        lockedApiKey: String? = null,
        unlockedApiKey: String? = null,
    ) {
        val lockedEncrypted = withContext(ioDispatcher) { lockedApiKey?.trim()?.let { if (it.isEmpty()) "" else secretStore.encrypt(it) } }
        val unlockedEncrypted = withContext(ioDispatcher) { unlockedApiKey?.trim()?.let { if (it.isEmpty()) "" else secretStore.encrypt(it) } }
        dataStore.edit { prefs ->
            prefs[Keys.AGENT_ENABLED] = agent.enabled
            prefs[Keys.AGENT_LOCKED_MODEL] = agent.lockedModel.trim()
            prefs[Keys.AGENT_MCP_SERVERS] = AgentSettings.formatServers(agent.mcpServers)
            prefs[Keys.AGENT_WEB_SEARCH] = agent.webSearch
            prefs[Keys.AGENT_LOCKED_WRITES] = agent.lockedReversibleWrites
            prefs[Keys.AGENT_SEPARATE_PROFILES] = agent.separateProfiles
            prefs[Keys.PROFILE_LOCKED_MODEL] = agent.lockedProfile.model.trim()
            prefs[Keys.PROFILE_LOCKED_SERVERS] = AgentSettings.formatServers(agent.lockedProfile.mcpServers)
            prefs[Keys.PROFILE_UNLOCKED_MODEL] = agent.unlockedProfile.model.trim()
            prefs[Keys.PROFILE_UNLOCKED_SERVERS] = AgentSettings.formatServers(agent.unlockedProfile.mcpServers)
            prefs.putSecret(Keys.PROFILE_LOCKED_KEY_ENCRYPTED, lockedEncrypted)
            prefs.putSecret(Keys.PROFILE_UNLOCKED_KEY_ENCRYPTED, unlockedEncrypted)
        }
    }

    private fun MutablePreferences.putSecret(
        key: Preferences.Key<String>,
        encrypted: String?,
    ) {
        when {
            encrypted == null -> Unit
            encrypted.isEmpty() -> remove(key)
            else -> this[key] = encrypted
        }
    }

    /** Remove a chave salva do perfil avançado bloqueado ([locked]) ou desbloqueado. */
    suspend fun clearAgentProfileKey(locked: Boolean) {
        dataStore.edit { prefs ->
            prefs.remove(if (locked) Keys.PROFILE_LOCKED_KEY_ENCRYPTED else Keys.PROFILE_UNLOCKED_KEY_ENCRYPTED)
        }
    }

    suspend fun clearApiKey() {
        dataStore.edit { prefs -> prefs.remove(Keys.API_KEY_ENCRYPTED) }
    }

    private fun Preferences.toSettings(): AppSettings = AppSettings(
        baseUrl = this[Keys.BASE_URL].orEmpty(),
        model = this[Keys.MODEL].orEmpty(),
        systemPrompt = this[Keys.SYSTEM_PROMPT].orEmpty(),
        apiKey = this[Keys.API_KEY_ENCRYPTED]
            ?.let { encrypted -> runCatching { secretStore.decrypt(encrypted) }.getOrNull() }
            .orEmpty(),
        voice = VoiceSettings(
            engine = TtsEngine.fromKey(this[Keys.TTS_ENGINE]),
            model = this[Keys.TTS_MODEL]?.takeIf { it.isNotBlank() } ?: VoiceSettings.DEFAULT_TTS_MODEL,
            voice = this[Keys.TTS_VOICE]?.takeIf { it.isNotBlank() } ?: VoicePresets.DEFAULT.voice,
            instructions = this[Keys.TTS_INSTRUCTIONS] ?: VoicePresets.DEFAULT.instructions,
        ),
        sttMode = SttMode.fromKey(this[Keys.STT_MODE]),
        sttModel = this[Keys.STT_MODEL]?.takeIf { it.isNotBlank() } ?: DEFAULT_REMOTE_STT_MODEL,
        agent = toAgentSettings(),
    )

    /** Ausente = padrão out-of-the-box ([AgentSettings]); lista de servidores salva vazia vale. */
    private fun Preferences.toAgentSettings(): AgentSettings {
        val defaults = AgentSettings()
        return AgentSettings(
            enabled = this[Keys.AGENT_ENABLED] ?: defaults.enabled,
            lockedModel = this[Keys.AGENT_LOCKED_MODEL]?.takeIf { it.isNotBlank() } ?: defaults.lockedModel,
            mcpServers = this[Keys.AGENT_MCP_SERVERS]?.let(AgentSettings::parseServers) ?: defaults.mcpServers,
            webSearch = this[Keys.AGENT_WEB_SEARCH] ?: defaults.webSearch,
            lockedReversibleWrites = this[Keys.AGENT_LOCKED_WRITES] ?: defaults.lockedReversibleWrites,
            separateProfiles = this[Keys.AGENT_SEPARATE_PROFILES] ?: defaults.separateProfiles,
            lockedProfile = AgentProfileSettings(
                model = this[Keys.PROFILE_LOCKED_MODEL]?.takeIf { it.isNotBlank() } ?: defaults.lockedProfile.model,
                apiKey = decryptOrEmpty(this[Keys.PROFILE_LOCKED_KEY_ENCRYPTED]),
                mcpServers = this[Keys.PROFILE_LOCKED_SERVERS]?.let(AgentSettings::parseServers) ?: defaults.lockedProfile.mcpServers,
            ),
            unlockedProfile = AgentProfileSettings(
                model = this[Keys.PROFILE_UNLOCKED_MODEL]?.takeIf { it.isNotBlank() } ?: defaults.unlockedProfile.model,
                apiKey = decryptOrEmpty(this[Keys.PROFILE_UNLOCKED_KEY_ENCRYPTED]),
                mcpServers = this[Keys.PROFILE_UNLOCKED_SERVERS]?.let(AgentSettings::parseServers) ?: defaults.unlockedProfile.mcpServers,
            ),
        )
    }

    private fun decryptOrEmpty(encrypted: String?): String =
        encrypted?.let { runCatching { secretStore.decrypt(it) }.getOrNull() }.orEmpty()

    private object Keys {
        val BASE_URL = stringPreferencesKey("base_url")
        val MODEL = stringPreferencesKey("model")
        val SYSTEM_PROMPT = stringPreferencesKey("system_prompt")
        val API_KEY_ENCRYPTED = stringPreferencesKey("api_key_encrypted")
        val ALWAYS_LISTENING = booleanPreferencesKey("always_listening")
        val LISTEN_WITH_APP_OPEN = booleanPreferencesKey("listen_with_app_open")
        val THEME_ID = stringPreferencesKey("theme_id")
        val APPEARANCE_MODE = stringPreferencesKey("appearance_mode")
        val TTS_ENGINE = stringPreferencesKey("tts_engine")
        val TTS_MODEL = stringPreferencesKey("tts_model")
        val TTS_VOICE = stringPreferencesKey("tts_voice")
        val TTS_INSTRUCTIONS = stringPreferencesKey("tts_instructions")
        val STT_MODE = stringPreferencesKey("stt_mode")
        val STT_MODEL = stringPreferencesKey("stt_model")
        val AGENT_ENABLED = booleanPreferencesKey("agent_enabled")
        val AGENT_LOCKED_MODEL = stringPreferencesKey("agent_locked_model")
        val AGENT_MCP_SERVERS = stringPreferencesKey("agent_mcp_servers")
        val AGENT_WEB_SEARCH = booleanPreferencesKey("agent_web_search")
        val AGENT_LOCKED_WRITES = booleanPreferencesKey("agent_locked_reversible_writes")
        val AGENT_SEPARATE_PROFILES = booleanPreferencesKey("agent_separate_profiles")
        val PROFILE_LOCKED_MODEL = stringPreferencesKey("agent_profile_locked_model")
        val PROFILE_LOCKED_SERVERS = stringPreferencesKey("agent_profile_locked_servers")
        val PROFILE_LOCKED_KEY_ENCRYPTED = stringPreferencesKey("agent_profile_locked_key_encrypted")
        val PROFILE_UNLOCKED_MODEL = stringPreferencesKey("agent_profile_unlocked_model")
        val PROFILE_UNLOCKED_SERVERS = stringPreferencesKey("agent_profile_unlocked_servers")
        val PROFILE_UNLOCKED_KEY_ENCRYPTED = stringPreferencesKey("agent_profile_unlocked_key_encrypted")
    }
}

private const val SETTINGS_DATA_STORE_NAME = "settings"

/** Instância única (por processo) do DataStore de configurações. */
val Context.settingsDataStore: DataStore<Preferences> by preferencesDataStore(
    name = SETTINGS_DATA_STORE_NAME,
)
