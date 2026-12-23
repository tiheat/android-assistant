package com.tiago.androidassistant.data

import com.tiago.androidassistant.audio.tts.RemoteTtsConfig
import com.tiago.androidassistant.net.CleartextPolicy
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withTimeoutOrNull

/** Motor de voz (TTS) das respostas. */
enum class TtsEngine {
    /** TextToSpeech do Android, no aparelho (padrão; funciona sem rede). */
    ANDROID,

    /** `/v1/audio/speech` do LiteLLM configurado; cai para [ANDROID] se falhar. */
    LITELLM,
    ;

    companion object {
        fun fromKey(key: String?): TtsEngine = entries.firstOrNull { it.name == key } ?: ANDROID
    }
}

/** Preferências de voz. Base URL e API key são as mesmas do LLM. */
data class VoiceSettings(
    val engine: TtsEngine = TtsEngine.ANDROID,
    val model: String = DEFAULT_TTS_MODEL,
    val voice: String = VoicePresets.DEFAULT.voice,
    val instructions: String = VoicePresets.DEFAULT.instructions,
) {
    companion object {
        /** Nome do modelo no LiteLLM do usuário (`model_name`, modo `audio_speech`). */
        const val DEFAULT_TTS_MODEL = "openai/gpt-4o-mini-tts"
    }
}

/** Preset de voz + tom aplicável com um toque. */
data class VoicePreset(val id: String, val voice: String, val instructions: String)

object VoicePresets {
    /** Vozes aceitas pelo gpt-4o-mini-tts (lista devolvida pela própria API num 400). */
    val OPENAI_VOICES = listOf(
        "marin", "cedar", "coral", "sage", "alloy", "ash", "ballad",
        "echo", "fable", "nova", "onyx", "shimmer", "verse",
    )

    val DEFAULT = VoicePreset(
        id = "lume",
        voice = "marin",
        instructions = "Fale em português do Brasil, com voz calma, calorosa e próxima, " +
            "como um amigo atento. Ritmo moderado, entonação natural e um leve sorriso na voz. " +
            "Faça pausas curtas entre as ideias.",
    )

    val SOFT = VoicePreset(
        id = "lume_suave",
        voice = "sage",
        instructions = "Fale em português do Brasil, devagar e com voz baixa, serena e acolhedora, " +
            "como numa conversa tranquila à noite. Sem pressa, com pausas suaves e tom reconfortante.",
    )

    val BRIGHT = VoicePreset(
        id = "lume_animado",
        voice = "coral",
        instructions = "Fale em português do Brasil, com energia leve e simpática, tom alegre e caloroso. " +
            "Ritmo um pouco mais ágil, sem exagero, sempre claro e próximo.",
    )

    val ALL = listOf(DEFAULT, SOFT, BRIGHT)

    /** Preset que bate exatamente com voz + instruções atuais, ou null (personalizado). */
    fun match(voice: String, instructions: String): VoicePreset? =
        ALL.firstOrNull { it.voice == voice.trim() && it.instructions == instructions.trim() }
}

/**
 * Config do TTS remoto a partir das configurações, ou null quando a voz deve ser a do
 * aparelho (motor Android, URL inválida ou `http://` fora da [policy], modelo/voz vazios).
 */
fun AppSettings.remoteTtsConfig(policy: CleartextPolicy = CleartextPolicy.HttpsOnly): RemoteTtsConfig? {
    if (voice.engine != TtsEngine.LITELLM) return null
    if (SettingsValidator.validateBaseUrl(baseUrl, policy) != null) return null
    if (voice.model.isBlank() || voice.voice.isBlank()) return null
    return RemoteTtsConfig(
        baseUrl = baseUrl.trim(),
        model = voice.model.trim(),
        voice = voice.voice.trim(),
        instructions = voice.instructions.trim(),
        apiKey = apiKey.ifBlank { null },
    )
}

/**
 * Valor atual de [settings] ou, se ainda não houve a primeira leitura (`null`), espera por ela
 * até [timeoutMs]. Devolve `null` se o tempo acabar (quem chama cai para o padrão on-device).
 */
suspend fun awaitFirstSettings(settings: StateFlow<AppSettings?>, timeoutMs: Long): AppSettings? =
    settings.value ?: withTimeoutOrNull(timeoutMs) { settings.filterNotNull().first() }
