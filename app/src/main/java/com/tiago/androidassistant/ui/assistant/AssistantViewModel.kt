package com.tiago.androidassistant.ui.assistant

import android.content.Context
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider.AndroidViewModelFactory.Companion.APPLICATION_KEY
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import com.tiago.androidassistant.AppContainer
import com.tiago.androidassistant.core.AssistantController
import com.tiago.androidassistant.core.AssistantState
import com.tiago.androidassistant.core.ConversationMessage
import com.tiago.androidassistant.core.PendingUnlock
import com.tiago.androidassistant.core.UnlockSource
import com.tiago.androidassistant.core.isTurnActive
import com.tiago.androidassistant.data.AppSettings
import com.tiago.androidassistant.data.ListeningPreference
import com.tiago.androidassistant.net.LocalNetwork
import com.tiago.androidassistant.service.AssistantService
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.mapLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

data class AssistantUiState(
    val status: AssistantState = AssistantState.Stopped,
    val messages: List<ConversationMessage> = emptyList(),
    /** Aviso da última interação ou falha ao iniciar. */
    val notice: String? = null,
    /** `null` enquanto as configurações não foram lidas. */
    val configured: Boolean? = null,
    /** RECORD_AUDIO negada: a tela oferece abrir os ajustes do app. */
    val micPermissionDenied: Boolean = false,
    /** Modo "sempre ouvindo" (persistido; restaurado no boot/atualização). */
    val alwaysListening: Boolean = false,
    /** Há um pedido esperando o desbloqueio do celular (ADR 0026). */
    val awaitingUnlock: Boolean = false,
    /** Fala já transcrita (wake word ou microfone) que o composer mostra antes do envio automático (issue #98). */
    val voiceDraft: String? = null,
)

/** Liga/desliga o foreground service de escuta (abstraído para não segurar Context na VM). */
interface ListeningService {
    /** `null` = pedido de início aceito; senão o motivo da recusa. */
    fun start(): String?

    /** Invocação do assistente (sem wake word); mesmo contrato de [start]. */
    fun invoke(): String?
    fun stop()
}

private class AndroidListeningService(private val appContext: Context) : ListeningService {
    override fun start(): String? = AssistantService.start(appContext)
    override fun invoke(): String? = AssistantService.invoke(appContext)
    override fun stop() = AssistantService.stop(appContext)
}

private data class LocalUi(val startError: String? = null, val micDenied: Boolean = false)

class AssistantViewModel(
    private val controller: AssistantController,
    settings: Flow<AppSettings>,
    private val service: ListeningService,
    private val preference: ListeningPreference,
) : ViewModel() {

    private val local = MutableStateFlow(LocalUi())

    val uiState: StateFlow<AssistantUiState> = combine(
        controller.state,
        controller.messages,
        controller.notice,
        settings.map<AppSettings, Boolean?> { it.isConfigured }.catch { emit(false) },
        combine(
            combine(local, preference.alwaysListening.catch { emit(false) }, controller.pendingUnlock, ::Triple),
            controller.voiceDraft,
            ::Pair,
        ),
    ) { status, messages, notice, configured, (triple, draft) ->
        val (ui, always, pending) = triple
        AssistantUiState(
            status = status,
            messages = messages,
            notice = ui.startError ?: notice,
            configured = configured,
            micPermissionDenied = ui.micDenied,
            alwaysListening = always,
            awaitingUnlock = pending != null,
            voiceDraft = draft,
        )
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), AssistantUiState())

    /** URL base na LAN: no Android 17 a tela pede ACCESS_LOCAL_NETWORK junto das outras permissões. */
    val needsLocalNetwork: StateFlow<Boolean> = settings
        .map { it.baseUrl }
        .distinctUntilChanged()
        .mapLatest { url -> withContext(Dispatchers.IO) { LocalNetwork.needsPermission(url) } }
        .catch { emit(false) }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), false)

    /**
     * Turno em curso, direto do controlador. O [uiState] começa em [AssistantUiState] padrão
     * (fora de turno) até o primeiro collect: não serve para decidir se a resposta já acabou.
     */
    val turnActive: Flow<Boolean> = controller.state.map { it.isTurnActive }

    private val _invocationStart = MutableStateFlow<Long?>(null)

    /**
     * Id da última mensagem antes da invocação atual: a superfície de assistência (que
     * pode estar sobre a tela de bloqueio) mostra só o que veio depois.
     */
    val invocationStart: StateFlow<Long?> = _invocationStart

    /** Invocação do sistema; chamado com RECORD_AUDIO concedida. */
    fun invokeAssistant() {
        _invocationStart.value = controller.messages.value.lastOrNull()?.id ?: 0L
        local.value = LocalUi(startError = service.invoke())
    }

    /**
     * Painel aberto pela wake word: a interação já está em curso no controlador; só marca a
     * partir de onde mostrar a conversa (não invoca de novo).
     */
    fun attachToWakeTurn() {
        _invocationStart.value = controller.messages.value.lastOrNull()?.id ?: 0L
    }

    /** Pedido esperando o desbloqueio: o painel pede o desbloqueio do sistema para ele. */
    val pendingUnlock: StateFlow<PendingUnlock?> = controller.pendingUnlock

    /** `requestDismissKeyguard` deu certo (o `ACTION_USER_PRESENT` é o caminho reserva). */
    fun onUnlockSucceeded() = controller.onDeviceUnlocked(UnlockSource.KEYGUARD_CALLBACK)

    /** O usuário cancelou o desbloqueio (ou deu erro): "Tudo bem, não vou fazer". */
    fun onUnlockCancelled() = controller.onUnlockCancelled()

    /** A superfície de assistência fechou: solta a sessão se era só da invocação. */
    fun endInvocation() = controller.endInvocation()

    /** Chamado depois de RECORD_AUDIO concedida. */
    fun startListening() {
        local.value = LocalUi(startError = service.start())
    }

    /** Parar escuta: desliga também o modo sempre ouvindo (senão voltaria no boot). */
    fun stopListening() {
        viewModelScope.launch { preference.setAlwaysListening(false) }
        service.stop()
    }

    /** Liga/desliga o modo sempre ouvindo; ligar já inicia a escuta (com RECORD_AUDIO concedida). */
    fun setAlwaysListening(enabled: Boolean) {
        viewModelScope.launch {
            preference.setAlwaysListening(enabled)
            if (enabled) startListening() else service.stop()
        }
    }

    fun cancelTurn() = controller.cancelTurn()

    /**
     * Microfone do composer (issue #94): captura um comando falado agora, sem wake word (mesmo
     * caminho da invocação: sessão de uma interação ou antecipa a escuta contínua). Pedido por voz,
     * então a resposta é falada (ADR 0031). Chamado com RECORD_AUDIO concedida.
     */
    fun startVoiceCommand() {
        local.value = LocalUi(startError = service.invoke())
    }

    fun sendText(text: String) = controller.submitText(text)

    fun clearConversation() = controller.clearConversation()

    fun onMicPermissionDenied() {
        local.value = LocalUi(startError = MIC_DENIED, micDenied = true)
    }

    fun dismissNotice() {
        local.value = LocalUi()
        controller.dismissNotice()
    }

    companion object {
        const val MIC_DENIED = "Sem a permissão de microfone o assistente não consegue ouvir."

        val Factory = viewModelFactory {
            initializer {
                val app = checkNotNull(this[APPLICATION_KEY])
                val container = AppContainer.get(app)
                AssistantViewModel(
                    controller = container.assistantController,
                    settings = container.settingsRepository.settings,
                    service = AndroidListeningService(app.applicationContext),
                    preference = container.settingsRepository,
                )
            }
        }
    }
}
