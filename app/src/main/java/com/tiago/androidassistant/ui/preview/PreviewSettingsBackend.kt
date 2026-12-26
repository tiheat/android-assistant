package com.tiago.androidassistant.ui.preview

import com.tiago.androidassistant.audio.stt.TranscriptionConfig
import com.tiago.androidassistant.audio.tts.RemoteTtsConfig
import com.tiago.androidassistant.data.AgentSettings
import com.tiago.androidassistant.data.AppSettings
import com.tiago.androidassistant.data.ListeningMode
import com.tiago.androidassistant.data.SttMode
import com.tiago.androidassistant.data.VoiceSettings
import com.tiago.androidassistant.llm.LlmConfig
import com.tiago.androidassistant.llm.ModelCatalogResult
import com.tiago.androidassistant.net.CleartextPolicy
import com.tiago.androidassistant.ui.settings.SettingsBackend
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flowOf

/**
 * Backend em memória das previews e prints de Configurações (dados fictícios, sem rede nem
 * DataStore): nada é gravado e as ações não fazem nada.
 */
class PreviewSettingsBackend(
    private val settings: AppSettings,
    private val mode: ListeningMode = ListeningMode.OFF,
    private val active: Boolean = false,
    private val models: ModelCatalogResult = ModelCatalogResult(emptyList(), typed = true),
) : SettingsBackend {
    override val cleartextPolicy: CleartextPolicy = CleartextPolicy.HttpsOnly
    override suspend fun read(): AppSettings = settings
    override suspend fun saveConnection(baseUrl: String, model: String, systemPrompt: String, apiKey: String?) = Unit
    override suspend fun clearApiKey() = Unit
    override suspend fun saveVoice(voice: VoiceSettings) = Unit
    override suspend fun saveTranscription(mode: SttMode, model: String) = Unit
    override suspend fun saveAgent(settings: AgentSettings, lockedApiKey: String?, unlockedApiKey: String?) = Unit
    override suspend fun clearAgentProfileKey(locked: Boolean) = Unit
    override suspend fun testChat(config: LlmConfig): String? = "ok"
    override suspend fun testTranscription(config: TranscriptionConfig) = Unit
    override suspend fun previewVoice(config: RemoteTtsConfig, text: String) = Unit
    override fun stopVoicePreview() = Unit
    override suspend fun listModels(config: LlmConfig): ModelCatalogResult = models
    override suspend fun needsLocalNetwork(baseUrl: String): Boolean = false
    override fun localNetworkGranted(): Boolean = true
    override val listeningMode: Flow<ListeningMode> = flowOf(mode)
    override val sessionActive: Flow<Boolean> = flowOf(active)
    override suspend fun setListeningMode(mode: ListeningMode) = Unit
    override fun startListening(): String? = null
    override fun stopListening() = Unit
    override fun now(): Long = 0L
}
