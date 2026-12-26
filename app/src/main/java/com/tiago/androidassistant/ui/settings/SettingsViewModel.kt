package com.tiago.androidassistant.ui.settings

import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider.AndroidViewModelFactory.Companion.APPLICATION_KEY
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import com.tiago.androidassistant.AppContainer
import com.tiago.androidassistant.audio.stt.DEFAULT_REMOTE_STT_MODEL
import com.tiago.androidassistant.data.AgentSettings
import com.tiago.androidassistant.data.AppSettings
import com.tiago.androidassistant.data.SettingsFieldError
import com.tiago.androidassistant.data.SettingsValidator
import com.tiago.androidassistant.data.SttMode
import com.tiago.androidassistant.data.VoiceSettings
import com.tiago.androidassistant.net.CleartextPolicy
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

/**
 * Rascunho de Configurações (o que está nos campos e ainda não foi salvo) e o andamento das ações
 * (salvar, testar, prévia de voz). Fica no [SettingsViewModel] para sobreviver à recriação da
 * Activity (rotação, tema, idioma; ADR 0029): antes vivia em `remember` na tela e era recarregado do
 * repositório, apagando o que o usuário tinha digitado.
 */
@Stable
class SettingsFormState {
    /** O rascunho já recebeu as configurações salvas (só uma vez por tela aberta). */
    var loaded by mutableStateOf(false)
        private set

    var baseUrl by mutableStateOf("")
    var model by mutableStateOf("")
    var systemPrompt by mutableStateOf("")
    var apiKeyInput by mutableStateOf("")
    var hasStoredKey by mutableStateOf(false)

    var baseUrlError by mutableStateOf<SettingsFieldError?>(null)
    var modelError by mutableStateOf<SettingsFieldError?>(null)
    var isSaving by mutableStateOf(false)
    var isTesting by mutableStateOf(false)
    var feedback by mutableStateOf<Feedback?>(null)

    var voice by mutableStateOf(VoiceSettings())
    var voiceFeedback by mutableStateOf<Feedback?>(null)
    var isSavingVoice by mutableStateOf(false)
    var previewJob by mutableStateOf<Job?>(null)
    var sttMode by mutableStateOf(SttMode.ON_DEVICE)
    var sttModel by mutableStateOf(DEFAULT_REMOTE_STT_MODEL)
    var sttBusy by mutableStateOf(false)
    var sttTesting by mutableStateOf(false)
    var sttFeedback by mutableStateOf<Feedback?>(null)
    var agentForm by mutableStateOf(AgentForm())

    /**
     * O teste de conexão precisa de ACCESS_LOCAL_NETWORK: a tela atual pede a permissão (o launcher
     * é da composição, não do ViewModel) e refaz o teste com a resposta.
     */
    var localNetworkRequested by mutableStateOf(false)
    var retestAfterLocalNetwork by mutableStateOf(false)

    /** Preenche o rascunho com o que está salvo; ignorado depois da primeira vez. */
    fun load(saved: AppSettings, cleartextPolicy: CleartextPolicy) {
        if (loaded) return
        baseUrl = saved.baseUrl
        // Instalação nova: sugere o alias padrão do desbloqueado (ADR 0024); só grava ao salvar.
        model = saved.model.ifBlank { AgentSettings.DEFAULT_UNLOCKED_MODEL }
        systemPrompt = saved.systemPrompt
        hasStoredKey = saved.hasApiKey
        voice = saved.voice
        sttMode = saved.sttMode
        sttModel = saved.sttModel
        agentForm = AgentForm.from(saved.agent)
        // URL http:// salva por build debug/versão anterior: sinaliza já ao abrir em release.
        baseUrlError = SettingsValidator.validateBaseUrl(saved.baseUrl, cleartextPolicy)
            .takeUnless { it == SettingsFieldError.REQUIRED }
        loaded = true
    }
}

/**
 * Dono do rascunho de Configurações e do escopo das ações: salvar/testar seguem até o fim mesmo se
 * a Activity for recriada no meio. Escopo da entrada de navegação: sair de Configurações limpa o
 * rascunho e para a prévia de voz.
 */
class SettingsViewModel(
    readSettings: suspend () -> AppSettings,
    cleartextPolicy: CleartextPolicy,
    private val stopVoicePreview: () -> Unit,
) : ViewModel() {

    val form = SettingsFormState()

    /** Escopo das ações da tela (não o da composição, que morre na rotação). */
    val scope: CoroutineScope get() = viewModelScope

    init {
        viewModelScope.launch { form.load(readSettings(), cleartextPolicy) }
    }

    override fun onCleared() {
        form.previewJob?.cancel()
        stopVoicePreview()
    }

    companion object {
        val Factory = viewModelFactory {
            initializer {
                val container = AppContainer.get(checkNotNull(this[APPLICATION_KEY]))
                SettingsViewModel(
                    readSettings = container.settingsRepository::read,
                    cleartextPolicy = container.cleartextPolicy,
                    stopVoicePreview = container::stopVoicePreview,
                )
            }
        }
    }
}
