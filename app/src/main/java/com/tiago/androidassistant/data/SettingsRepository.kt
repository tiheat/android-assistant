package com.tiago.androidassistant.data

import android.content.Context
import androidx.datastore.core.DataStore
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

/** Preferência do modo "escuta sempre ligada" (separada para a UI testar sem DataStore). */
interface ListeningPreference {
    val alwaysListening: Flow<Boolean>
    suspend fun setAlwaysListening(enabled: Boolean)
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
    )

    private object Keys {
        val BASE_URL = stringPreferencesKey("base_url")
        val MODEL = stringPreferencesKey("model")
        val SYSTEM_PROMPT = stringPreferencesKey("system_prompt")
        val API_KEY_ENCRYPTED = stringPreferencesKey("api_key_encrypted")
        val ALWAYS_LISTENING = booleanPreferencesKey("always_listening")
        val THEME_ID = stringPreferencesKey("theme_id")
        val APPEARANCE_MODE = stringPreferencesKey("appearance_mode")
        val TTS_ENGINE = stringPreferencesKey("tts_engine")
        val TTS_MODEL = stringPreferencesKey("tts_model")
        val TTS_VOICE = stringPreferencesKey("tts_voice")
        val TTS_INSTRUCTIONS = stringPreferencesKey("tts_instructions")
        val STT_MODE = stringPreferencesKey("stt_mode")
        val STT_MODEL = stringPreferencesKey("stt_model")
    }
}

private const val SETTINGS_DATA_STORE_NAME = "settings"

/** Instância única (por processo) do DataStore de configurações. */
val Context.settingsDataStore: DataStore<Preferences> by preferencesDataStore(
    name = SETTINGS_DATA_STORE_NAME,
)
