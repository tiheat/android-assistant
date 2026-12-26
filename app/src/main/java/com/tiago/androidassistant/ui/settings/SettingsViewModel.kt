package com.tiago.androidassistant.ui.settings

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.content.ContextCompat
import com.tiago.androidassistant.core.isSessionActive
import com.tiago.androidassistant.net.LocalNetwork
import com.tiago.androidassistant.ui.assistant.AndroidListeningService
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.withContext
import androidx.annotation.StringRes
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider.AndroidViewModelFactory.Companion.APPLICATION_KEY
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import com.tiago.androidassistant.AppContainer
import com.tiago.androidassistant.R
import com.tiago.androidassistant.agent.AgentMode
import com.tiago.androidassistant.audio.stt.DEFAULT_REMOTE_STT_MODEL
import com.tiago.androidassistant.audio.stt.STT_SAMPLE_RATE
import com.tiago.androidassistant.audio.stt.TranscriptionConfig
import com.tiago.androidassistant.audio.stt.encodeWav16
import com.tiago.androidassistant.audio.tts.RemoteTtsConfig
import com.tiago.androidassistant.data.AgentSettings
import com.tiago.androidassistant.data.AppSettings
import com.tiago.androidassistant.data.ListeningMode
import com.tiago.androidassistant.data.SettingsFieldError
import com.tiago.androidassistant.data.SettingsValidator
import com.tiago.androidassistant.data.SttMode
import com.tiago.androidassistant.data.TtsEngine
import com.tiago.androidassistant.data.VoiceSettings
import com.tiago.androidassistant.data.remoteTtsConfig
import com.tiago.androidassistant.llm.ChatMessage
import com.tiago.androidassistant.llm.LlmConfig
import com.tiago.androidassistant.llm.LlmException
import com.tiago.androidassistant.llm.ModelCacheKey
import com.tiago.androidassistant.llm.ModelCatalogResult
import com.tiago.androidassistant.net.CleartextPolicy
import com.tiago.androidassistant.ui.designsystem.LumeFeedback
import com.tiago.androidassistant.ui.designsystem.LumeFeedbackKind
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeout
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** Tudo o que Configurações faz fora da tela, para o ViewModel testar com fakes na JVM. */
interface SettingsBackend {
    val cleartextPolicy: CleartextPolicy
    suspend fun read(): AppSettings
    suspend fun saveConnection(baseUrl: String, model: String, systemPrompt: String, apiKey: String?)
    suspend fun clearApiKey()
    suspend fun saveVoice(voice: VoiceSettings)
    suspend fun saveTranscription(mode: SttMode, model: String)
    suspend fun saveAgent(settings: AgentSettings, lockedApiKey: String?, unlockedApiKey: String?)
    suspend fun clearAgentProfileKey(locked: Boolean)

    /** Primeiro trecho de texto da resposta ao prompt de teste, ou `null` sem texto. */
    suspend fun testChat(config: LlmConfig): String?
    suspend fun testTranscription(config: TranscriptionConfig)
    suspend fun previewVoice(config: RemoteTtsConfig, text: String)
    fun stopVoicePreview()
    suspend fun listModels(config: LlmConfig): ModelCatalogResult

    /** Android 17+: host da LAN exige ACCESS_LOCAL_NETWORK. */
    suspend fun needsLocalNetwork(baseUrl: String): Boolean
    fun localNetworkGranted(): Boolean

    val listeningMode: Flow<ListeningMode>
    val sessionActive: Flow<Boolean>
    suspend fun setListeningMode(mode: ListeningMode)

    /** Liga a escuta (serviço em primeiro plano); `null` = pedido aceito. */
    fun startListening(): String?
    fun stopListening()
    fun now(): Long = System.currentTimeMillis()
}

/** Resolve textos (o contexto do app no aparelho; um fake nos testes). */
fun interface SettingsStrings {
    fun get(@StringRes id: Int, vararg args: Any): String
}

/** Seletor de modelos aberto (§5.2). */
data class ModelPickerState(
    val field: ModelField,
    val query: String = "",
    val showAll: Boolean = false,
    val loading: Boolean = false,
    val result: ModelCatalogResult? = null,
    val error: LumeFeedback? = null,
    /** URL base inválida no rascunho: não há o que buscar. */
    val needsConnection: Boolean = false,
    val host: String? = null,
)

/**
 * Rascunho de Configurações (o que está nos campos e ainda não foi salvo) e o andamento das ações.
 * Fica no [SettingsViewModel] para sobreviver à recriação da Activity e à navegação entre o hub e
 * as páginas (ADR 0032, ADR 0033). Os `saved*` são o que está gravado, para o selo "Não salvo".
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

    var voice by mutableStateOf(VoiceSettings())
    var isSavingVoice by mutableStateOf(false)
    var previewJob by mutableStateOf<Job?>(null)
    var sttMode by mutableStateOf(SttMode.ON_DEVICE)
    var sttModel by mutableStateOf(DEFAULT_REMOTE_STT_MODEL)
    var sttTesting by mutableStateOf(false)
    var agentForm by mutableStateOf(AgentForm())

    private var savedConnection by mutableStateOf(Triple("", "", ""))
    private var savedVoice by mutableStateOf(Triple(VoiceSettings(), SttMode.ON_DEVICE, DEFAULT_REMOTE_STT_MODEL))
    private var savedAgent by mutableStateOf(AgentForm())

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
        markConnectionSaved()
        markVoiceSaved()
        markAgentSaved()
        // URL http:// salva por build debug/versão anterior: sinaliza já ao abrir em release.
        baseUrlError = SettingsValidator.validateBaseUrl(saved.baseUrl, cleartextPolicy)
            .takeUnless { it == SettingsFieldError.REQUIRED }
        loaded = true
    }

    fun markConnectionSaved() {
        savedConnection = Triple(baseUrl, model, systemPrompt)
    }

    fun markVoiceSaved() {
        savedVoice = Triple(voice, sttMode, sttModel)
    }

    fun markAgentSaved() {
        savedAgent = agentForm.normalized()
    }

    val connectionDirty: Boolean
        get() = loaded && (Triple(baseUrl, model, systemPrompt) != savedConnection || apiKeyInput.isNotBlank())

    val voiceDirty: Boolean
        get() = loaded && Triple(voice, sttMode, sttModel) != savedVoice

    val agentDirty: Boolean
        get() = loaded && agentForm.normalized() != savedAgent

    fun isDirty(page: SettingsPage): Boolean = when (page.owner) {
        SettingsPage.CONNECTION -> connectionDirty
        SettingsPage.VOICE -> voiceDirty
        SettingsPage.AGENT -> agentDirty
        else -> false
    }

    val dirtyPages: List<SettingsPage> get() = SettingsPage.drafts.filter(::isDirty)

    /** Volta ao que está salvo (Descartar no diálogo de saída). */
    fun discard() {
        val (url, m, prompt) = savedConnection
        baseUrl = url
        model = m
        systemPrompt = prompt
        apiKeyInput = ""
        baseUrlError = null
        modelError = null
        val (v, mode, stt) = savedVoice
        voice = v
        sttMode = mode
        sttModel = stt
        agentForm = savedAgent.copy(lockedProfile = savedAgent.lockedProfile, unlockedProfile = savedAgent.unlockedProfile)
    }

    private fun AgentForm.normalized() = copy(busy = false)
}

/**
 * Dono do rascunho de Configurações e do escopo das ações: salvar/testar seguem até o fim mesmo se
 * a Activity for recriada no meio. Escopo da entrada de navegação: sair de Configurações limpa o
 * rascunho, o cache de modelos (só em memória) e para a prévia de voz.
 */
class SettingsViewModel(
    private val backend: SettingsBackend,
    private val strings: SettingsStrings,
    initialPage: SettingsPage = SettingsPage.HUB,
) : ViewModel() {

    val form = SettingsFormState()

    val cleartextPolicy: CleartextPolicy get() = backend.cleartextPolicy

    /** Escopo das ações da tela (não o da composição, que morre na rotação). */
    val scope: CoroutineScope get() = viewModelScope

    /** Página aberta; sobrevive à rotação e à troca entre uma e duas colunas. */
    var page by mutableStateOf(initialPage)
        private set

    /** Uma mensagem por página (§5.1): uma ação nova substitui a anterior. */
    val feedback = mutableStateMapOf<SettingsPage, LumeFeedback>()

    /** Seletor aberto; o setter interno serve às previews do catálogo. */
    var picker by mutableStateOf<ModelPickerState?>(null)
        internal set

    /** Modo de escuta escolhido enquanto a tela pede o microfone (sobrevive à rotação). */
    var pendingListeningMode: ListeningMode? = null

    /** Diálogo "Descartar alterações?" aberto. */
    var confirmExit by mutableStateOf(false)

    val listeningMode: StateFlow<ListeningMode> = backend.listeningMode
        .catch { emit(ListeningMode.OFF) }
        .stateIn(viewModelScope, SharingStarted.Eagerly, ListeningMode.OFF)

    val sessionActive: StateFlow<Boolean> = backend.sessionActive
        .catch { emit(false) }
        .stateIn(viewModelScope, SharingStarted.Eagerly, false)

    /** Ids que o servidor listou na última busca de cada campo (selo "não encontrado no servidor"). */
    val fieldModels = mutableStateMapOf<ModelField, List<String>>()

    private val modelCache = HashMap<String, ModelCatalogResult>()
    private var pickerJob: Job? = null
    private var feedbackSeq = 0L

    init {
        viewModelScope.launch { form.load(backend.read(), backend.cleartextPolicy) }
    }

    override fun onCleared() {
        form.previewJob?.cancel()
        backend.stopVoicePreview()
        modelCache.clear()
    }

    // ---------------------------------------------------------------------------------------
    // Navegação
    // ---------------------------------------------------------------------------------------

    fun open(target: SettingsPage) {
        page = target
    }

    /**
     * Voltar: sobe um nível. No hub (ou em duas colunas, numa página de primeiro nível) devolve
     * `true` quando a tela pode fechar; com rascunho não salvo abre o diálogo e devolve `false`.
     */
    fun back(wide: Boolean): Boolean {
        val parent = page.parent
        if (parent != null && !(wide && parent == SettingsPage.HUB)) {
            page = parent
            return false
        }
        if (form.dirtyPages.isNotEmpty()) {
            confirmExit = true
            return false
        }
        return true
    }

    fun discardAndExit() {
        confirmExit = false
        form.discard()
        feedback.clear()
    }

    /** Salva todas as páginas com rascunho; [onDone] só quando todas deram certo. */
    fun saveAll(onDone: () -> Unit) {
        confirmExit = false
        scope.launch {
            val ok = form.dirtyPages.all { target ->
                when (target) {
                    SettingsPage.CONNECTION -> saveConnectionNow()
                    SettingsPage.VOICE -> saveVoiceNow()
                    SettingsPage.AGENT -> saveAgentNow()
                    else -> true
                }.also { if (!it) page = target }
            }
            if (ok) onDone()
        }
    }

    // ---------------------------------------------------------------------------------------
    // Área de resultado
    // ---------------------------------------------------------------------------------------

    private fun show(page: SettingsPage, kind: LumeFeedbackKind, summary: String, details: String? = null, action: String? = null) {
        feedback[page.owner] = LumeFeedback(kind, summary, details, action, id = ++feedbackSeq)
    }

    fun dismissFeedback(page: SettingsPage) {
        feedback.remove(page.owner)
    }

    /** Edição na página: some a mensagem anterior (menos o andamento). */
    fun edited(page: SettingsPage) {
        val current = feedback[page.owner] ?: return
        if (current.kind != LumeFeedbackKind.PROGRESS) feedback.remove(page.owner)
    }

    private fun clock(): String = SimpleDateFormat("HH:mm:ss", Locale.getDefault()).format(Date(backend.now()))

    private fun detailLines(
        @StringRes action: Int,
        endpoint: String? = null,
        model: String? = null,
        failure: ResultFailure? = null,
        startedAt: Long? = null,
        keyUsed: Boolean? = null,
        localNetwork: String? = null,
        count: Int? = null,
    ): String = SettingsResults.details(
        listOf(
            strings.get(R.string.settings_detail_action) to strings.get(action),
            strings.get(R.string.settings_detail_error) to failure?.errorType,
            strings.get(R.string.settings_detail_status) to failure?.status?.toString(),
            strings.get(R.string.settings_detail_endpoint) to endpoint,
            strings.get(R.string.settings_detail_model) to model,
            strings.get(R.string.settings_detail_count) to count?.toString(),
            strings.get(R.string.settings_detail_key) to keyUsed?.let {
                strings.get(if (it) R.string.settings_detail_key_draft else R.string.settings_detail_key_none)
            },
            strings.get(R.string.settings_detail_local_network) to localNetwork,
            strings.get(R.string.settings_detail_duration) to startedAt?.let {
                strings.get(R.string.settings_detail_duration_value, (backend.now() - it).coerceAtLeast(0))
            },
            strings.get(R.string.settings_detail_time) to clock(),
        ),
    )

    private suspend fun localNetworkState(baseUrl: String): String? =
        if (!backend.needsLocalNetwork(baseUrl)) {
            null
        } else {
            strings.get(if (backend.localNetworkGranted()) R.string.settings_detail_local_network_granted else R.string.settings_detail_local_network_denied)
        }

    private suspend fun failureFeedback(
        page: SettingsPage,
        e: Throwable,
        @StringRes action: Int,
        baseUrl: String,
        path: String,
        model: String?,
        startedAt: Long,
        keyUsed: Boolean,
        transcription: Boolean = false,
    ) {
        val blocked = !backend.localNetworkGranted() && backend.needsLocalNetwork(baseUrl)
        val failure = SettingsResults.failure(e, blocked, transcription)
        show(
            page,
            LumeFeedbackKind.ERROR,
            failure.summaryArg?.let { strings.get(failure.summary, it) } ?: strings.get(failure.summary),
            detailLines(
                action,
                endpoint = SettingsResults.endpoint(baseUrl, path, backend.cleartextPolicy),
                model = model,
                failure = failure,
                startedAt = startedAt,
                keyUsed = keyUsed,
                localNetwork = localNetworkState(baseUrl),
            ),
            action = if (failure.localNetwork) strings.get(R.string.settings_result_open_settings) else null,
        )
    }

    // ---------------------------------------------------------------------------------------
    // Conexão
    // ---------------------------------------------------------------------------------------

    private fun validateConnection(): Boolean {
        form.baseUrlError = SettingsValidator.validateBaseUrl(form.baseUrl, backend.cleartextPolicy)
        form.modelError = SettingsValidator.validateModel(form.model)
        val summary = SettingsResults.validationSummary(form.baseUrlError, form.modelError) ?: return true
        show(SettingsPage.CONNECTION, LumeFeedbackKind.ERROR, strings.get(summary))
        return false
    }

    fun saveConnection() {
        if (form.isSaving || form.isTesting) return
        scope.launch { saveConnectionNow() }
    }

    private suspend fun saveConnectionNow(): Boolean {
        if (!validateConnection()) return false
        form.isSaving = true
        show(SettingsPage.CONNECTION, LumeFeedbackKind.PROGRESS, strings.get(R.string.settings_result_saving))
        return try {
            val newKey = form.apiKeyInput.takeIf { it.isNotBlank() }
            backend.saveConnection(form.baseUrl, form.model, form.systemPrompt, newKey)
            form.hasStoredKey = backend.read().hasApiKey
            if (newKey != null) form.apiKeyInput = ""
            form.markConnectionSaved()
            show(SettingsPage.CONNECTION, LumeFeedbackKind.SUCCESS, strings.get(R.string.settings_result_connection_saved))
            true
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            show(
                SettingsPage.CONNECTION,
                LumeFeedbackKind.ERROR,
                strings.get(R.string.settings_result_connection_save_failed),
                detailLines(R.string.settings_action_save, failure = ResultFailure(0, errorType = SettingsResults.errorType(e))),
            )
            false
        } finally {
            form.isSaving = false
        }
    }

    /** [permissionAsked]: a tela já pediu ACCESS_LOCAL_NETWORK e refaz o teste com a resposta. */
    fun testConnection(permissionAsked: Boolean = false) {
        if (form.isSaving || form.isTesting) return
        if (!validateConnection()) return
        scope.launch {
            val baseUrl = form.baseUrl.trim()
            if (!permissionAsked && !backend.localNetworkGranted() && backend.needsLocalNetwork(baseUrl)) {
                form.retestAfterLocalNetwork = true
                form.localNetworkRequested = true
                return@launch
            }
            form.isTesting = true
            show(SettingsPage.CONNECTION, LumeFeedbackKind.PROGRESS, strings.get(R.string.settings_result_testing))
            val started = backend.now()
            val key = form.apiKeyInput.trim().ifEmpty { backend.read().apiKey }
            val model = form.model.trim()
            try {
                val text = withTimeout(SettingsResults.TEST_TIMEOUT_S * 1_000L) {
                    backend.testChat(LlmConfig(baseUrl = baseUrl, model = model, apiKey = key.ifEmpty { null }))
                }
                show(
                    SettingsPage.CONNECTION,
                    LumeFeedbackKind.SUCCESS,
                    strings.get(if (text.isNullOrBlank()) R.string.settings_result_test_empty else R.string.settings_result_test_ok),
                    detailLines(
                        R.string.settings_action_test_connection,
                        endpoint = SettingsResults.endpoint(baseUrl, "chat/completions", backend.cleartextPolicy),
                        model = model,
                        startedAt = started,
                        keyUsed = key.isNotEmpty(),
                        localNetwork = localNetworkState(baseUrl),
                    ),
                )
                // Lista de modelos da Conexão em segundo plano, sem mensagem a mais (§5.2).
                refreshModels(ModelField.CONNECTION)
            } catch (e: TimeoutCancellationException) {
                failureFeedback(SettingsPage.CONNECTION, LlmException.Timeout(e), R.string.settings_action_test_connection, baseUrl, "chat/completions", model, started, key.isNotEmpty())
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                failureFeedback(SettingsPage.CONNECTION, e, R.string.settings_action_test_connection, baseUrl, "chat/completions", model, started, key.isNotEmpty())
            } finally {
                form.isTesting = false
            }
        }
    }

    fun removeStoredKey() {
        if (form.isSaving || form.isTesting) return
        scope.launch {
            try {
                backend.clearApiKey()
                form.hasStoredKey = false
                form.apiKeyInput = ""
                show(SettingsPage.CONNECTION, LumeFeedbackKind.SUCCESS, strings.get(R.string.settings_result_key_removed))
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                show(SettingsPage.CONNECTION, LumeFeedbackKind.ERROR, strings.get(R.string.settings_result_save_failed))
            }
        }
    }

    // ---------------------------------------------------------------------------------------
    // Voz e transcrição (um Salvar só, Q3)
    // ---------------------------------------------------------------------------------------

    fun saveVoice() {
        if (form.isSavingVoice) return
        scope.launch { saveVoiceNow() }
    }

    private suspend fun saveVoiceNow(): Boolean {
        form.isSavingVoice = true
        show(SettingsPage.VOICE, LumeFeedbackKind.PROGRESS, strings.get(R.string.settings_result_saving))
        return try {
            backend.saveVoice(form.voice)
            backend.saveTranscription(form.sttMode, form.sttModel)
            form.sttModel = backend.read().sttModel
            form.markVoiceSaved()
            show(SettingsPage.VOICE, LumeFeedbackKind.SUCCESS, strings.get(R.string.settings_result_voice_saved))
            true
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            show(
                SettingsPage.VOICE,
                LumeFeedbackKind.ERROR,
                strings.get(R.string.settings_result_save_failed),
                detailLines(R.string.settings_action_save, failure = ResultFailure(0, errorType = SettingsResults.errorType(e))),
            )
            false
        } finally {
            form.isSavingVoice = false
        }
    }

    /** Toca a voz do rascunho (sem salvar) com a URL/chave da Conexão; tocar de novo para. */
    fun previewVoice(previewText: String) {
        form.previewJob?.let { job ->
            job.cancel()
            backend.stopVoicePreview()
            return
        }
        dismissFeedback(SettingsPage.VOICE)
        form.previewJob = scope.launch {
            val started = backend.now()
            try {
                val key = form.apiKeyInput.trim().ifEmpty { backend.read().apiKey }
                val config = AppSettings(
                    baseUrl = form.baseUrl,
                    model = form.model,
                    apiKey = key,
                    voice = form.voice.copy(engine = TtsEngine.LITELLM),
                ).remoteTtsConfig(backend.cleartextPolicy)
                if (config == null) {
                    show(
                        SettingsPage.VOICE,
                        LumeFeedbackKind.WARNING,
                        strings.get(R.string.settings_result_preview_needs_connection),
                        action = strings.get(R.string.settings_open_connection),
                    )
                } else {
                    backend.previewVoice(config, previewText)
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                val failure = SettingsResults.failure(e, localNetworkBlocked = false)
                show(
                    SettingsPage.VOICE,
                    LumeFeedbackKind.ERROR,
                    strings.get(R.string.settings_result_preview_failed),
                    detailLines(
                        R.string.settings_action_preview,
                        endpoint = SettingsResults.endpoint(form.baseUrl, "audio/speech", backend.cleartextPolicy),
                        model = form.voice.model,
                        failure = failure,
                        startedAt = started,
                    ),
                )
            } finally {
                form.previewJob = null
            }
        }
    }

    /**
     * Meio segundo de silêncio no endpoint de áudio com a URL e a chave da Conexão (mesmo que ainda
     * não salvas): valida URL (HTTPS em release), chave e se o modelo aceita áudio.
     */
    fun testTranscription() {
        if (form.sttTesting || form.isSavingVoice) return
        val urlError = SettingsValidator.validateBaseUrl(form.baseUrl, backend.cleartextPolicy)
        if (urlError != null) {
            show(
                SettingsPage.VOICE,
                LumeFeedbackKind.WARNING,
                strings.get(R.string.settings_result_stt_needs_connection),
                action = strings.get(R.string.settings_open_connection),
            )
            return
        }
        scope.launch {
            form.sttTesting = true
            show(SettingsPage.VOICE, LumeFeedbackKind.PROGRESS, strings.get(R.string.settings_result_testing_stt))
            val started = backend.now()
            val baseUrl = form.baseUrl.trim()
            val audioModel = form.sttModel.trim().ifEmpty { DEFAULT_REMOTE_STT_MODEL }
            val key = form.apiKeyInput.trim().ifEmpty { backend.read().apiKey }
            try {
                withTimeout(SettingsResults.TEST_TIMEOUT_S * 1_000L) {
                    backend.testTranscription(TranscriptionConfig(baseUrl = baseUrl, model = audioModel, apiKey = key.ifEmpty { null }))
                }
                show(
                    SettingsPage.VOICE,
                    LumeFeedbackKind.SUCCESS,
                    strings.get(R.string.settings_result_stt_ok),
                    detailLines(
                        R.string.settings_action_test_stt,
                        endpoint = SettingsResults.endpoint(baseUrl, "audio/transcriptions", backend.cleartextPolicy),
                        model = audioModel,
                        startedAt = started,
                        keyUsed = key.isNotEmpty(),
                    ),
                )
            } catch (e: TimeoutCancellationException) {
                failureFeedback(SettingsPage.VOICE, LlmException.Timeout(e), R.string.settings_action_test_stt, baseUrl, "audio/transcriptions", audioModel, started, key.isNotEmpty(), transcription = true)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                failureFeedback(SettingsPage.VOICE, e, R.string.settings_action_test_stt, baseUrl, "audio/transcriptions", audioModel, started, key.isNotEmpty(), transcription = true)
            } finally {
                form.sttTesting = false
            }
        }
    }

    // ---------------------------------------------------------------------------------------
    // Agente e perfis
    // ---------------------------------------------------------------------------------------

    fun saveAgent() {
        if (form.agentForm.busy) return
        scope.launch { saveAgentNow() }
    }

    private suspend fun saveAgentNow(): Boolean {
        val draft = form.agentForm
        form.agentForm = draft.copy(busy = true)
        show(SettingsPage.AGENT, LumeFeedbackKind.PROGRESS, strings.get(R.string.settings_result_saving))
        return try {
            backend.saveAgent(
                draft.toSettings(),
                lockedApiKey = draft.lockedProfile.apiKey.takeIf { it.isNotBlank() },
                unlockedApiKey = draft.unlockedProfile.apiKey.takeIf { it.isNotBlank() },
            )
            form.agentForm = AgentForm.from(backend.read().agent)
            form.markAgentSaved()
            show(SettingsPage.AGENT, LumeFeedbackKind.SUCCESS, strings.get(R.string.settings_result_agent_saved))
            true
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            form.agentForm = draft.copy(busy = false)
            show(
                SettingsPage.AGENT,
                LumeFeedbackKind.ERROR,
                strings.get(R.string.settings_result_save_failed),
                detailLines(R.string.settings_action_save, failure = ResultFailure(0, errorType = SettingsResults.errorType(e))),
            )
            false
        }
    }

    fun removeAgentProfileKey(mode: AgentMode) {
        if (form.agentForm.busy) return
        scope.launch {
            try {
                backend.clearAgentProfileKey(locked = mode == AgentMode.LOCKED)
                val saved = backend.read().agent
                val current = form.agentForm
                form.agentForm = current.copy(
                    lockedProfile = current.lockedProfile.copy(hasStoredKey = saved.lockedProfile.hasApiKey, apiKey = ""),
                    unlockedProfile = current.unlockedProfile.copy(hasStoredKey = saved.unlockedProfile.hasApiKey, apiKey = ""),
                )
                form.markAgentSaved()
                show(
                    SettingsPage.AGENT,
                    LumeFeedbackKind.SUCCESS,
                    strings.get(if (mode == AgentMode.LOCKED) R.string.settings_result_profile_key_removed_locked else R.string.settings_result_profile_key_removed_unlocked),
                )
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                show(SettingsPage.AGENT, LumeFeedbackKind.ERROR, strings.get(R.string.settings_result_save_failed))
            }
        }
    }

    // ---------------------------------------------------------------------------------------
    // Seletor de modelos (§5.2)
    // ---------------------------------------------------------------------------------------

    /** Valor atual do campo no rascunho. */
    fun modelValue(field: ModelField): String = when (field) {
        ModelField.CONNECTION -> form.model
        ModelField.TTS -> form.voice.model
        ModelField.STT -> form.sttModel
        ModelField.LOCKED -> form.agentForm.lockedModel
        ModelField.PROFILE_LOCKED -> form.agentForm.lockedProfile.model
        ModelField.PROFILE_UNLOCKED -> form.agentForm.unlockedProfile.model
    }

    /** Conexão do campo: URL da Conexão; chave do perfil (vazia usa a da Conexão) ou da Conexão. */
    private suspend fun modelConfig(field: ModelField): LlmConfig {
        val saved = backend.read()
        val connectionKey = form.apiKeyInput.trim().ifEmpty { saved.apiKey }
        val key = when (field) {
            ModelField.PROFILE_LOCKED -> form.agentForm.lockedProfile.apiKey.trim().ifEmpty { saved.agent.lockedProfile.apiKey }
            ModelField.PROFILE_UNLOCKED -> form.agentForm.unlockedProfile.apiKey.trim().ifEmpty { saved.agent.unlockedProfile.apiKey }
            else -> ""
        }.ifEmpty { connectionKey }
        return LlmConfig(baseUrl = form.baseUrl.trim(), model = "", apiKey = key.ifEmpty { null })
    }

    /** Abre o seletor: o cache aparece na hora e a lista é sempre buscada de novo. */
    fun openPicker(field: ModelField) {
        picker = ModelPickerState(field = field, host = HubStatus.host(form.baseUrl))
        refreshModels(field, showInPicker = true)
    }

    fun retryPicker() {
        val current = picker ?: return
        refreshModels(current.field, showInPicker = true)
    }

    fun closePicker() {
        pickerJob?.cancel()
        picker = null
    }

    fun pickerQuery(query: String) {
        picker = picker?.copy(query = query)
    }

    fun pickerShowAll() {
        picker = picker?.copy(showAll = true)
    }

    /** Escolha no seletor: entra no rascunho da página (o hub mostra "Não salvo"). */
    fun chooseModel(field: ModelField, id: String) {
        val agent = form.agentForm
        when (field) {
            ModelField.CONNECTION -> {
                form.model = id
                form.modelError = null
            }
            ModelField.TTS -> form.voice = form.voice.copy(model = id)
            ModelField.STT -> form.sttModel = id
            ModelField.LOCKED -> form.agentForm = agent.copy(lockedModel = id)
            ModelField.PROFILE_LOCKED -> form.agentForm = agent.copy(lockedProfile = agent.lockedProfile.copy(model = id))
            ModelField.PROFILE_UNLOCKED -> form.agentForm = agent.copy(unlockedProfile = agent.unlockedProfile.copy(model = id))
        }
        edited(field.page)
        closePicker()
    }

    private fun refreshModels(field: ModelField, showInPicker: Boolean = false) {
        val job = scope.launch {
            val config = modelConfig(field)
            if (SettingsValidator.validateBaseUrl(config.baseUrl, backend.cleartextPolicy) != null) {
                if (showInPicker) picker = picker?.copy(needsConnection = true, loading = false)
                return@launch
            }
            val cacheKey = ModelCacheKey.of(config.baseUrl, config.apiKey)
            val cached = modelCache[cacheKey]
            if (showInPicker) picker = picker?.copy(loading = cached == null, result = cached, error = null, needsConnection = false)
            val started = backend.now()
            try {
                val result = backend.listModels(config)
                modelCache[cacheKey] = result
                fieldModels[field] = result.models.map { it.id }
                if (showInPicker) picker = picker?.copy(loading = false, result = result, error = null)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                if (!showInPicker) return@launch
                val blocked = !backend.localNetworkGranted() && backend.needsLocalNetwork(config.baseUrl)
                val failure = SettingsResults.failure(e, blocked, timeoutS = MODEL_LIST_TIMEOUT_S)
                val error = LumeFeedback(
                    LumeFeedbackKind.ERROR,
                    strings.get(R.string.settings_result_models_failed),
                    detailLines(
                        R.string.settings_action_list_models,
                        endpoint = SettingsResults.endpoint(config.baseUrl, "models", backend.cleartextPolicy),
                        failure = failure,
                        startedAt = started,
                        keyUsed = config.apiKey != null,
                        localNetwork = localNetworkState(config.baseUrl),
                    ),
                    id = ++feedbackSeq,
                )
                picker = picker?.copy(loading = false, error = error)
            }
        }
        if (showInPicker) {
            pickerJob?.cancel()
            pickerJob = job
        }
    }

    // ---------------------------------------------------------------------------------------
    // Escuta (Sistema e permissões, issue #95)
    // ---------------------------------------------------------------------------------------

    /**
     * Muda o modo; vale na hora. Desligada para a escuta; Com o app aberto e Sempre ligam (a tela
     * já pediu o microfone). Sem microfone o modo não muda.
     */
    fun applyListeningMode(mode: ListeningMode, micGranted: Boolean) {
        scope.launch {
            dismissFeedback(SettingsPage.SYSTEM)
            if (mode != ListeningMode.OFF && !micGranted) {
                show(SettingsPage.SYSTEM, LumeFeedbackKind.ERROR, strings.get(R.string.settings_result_mic_denied), action = strings.get(R.string.settings_result_open_settings))
                return@launch
            }
            backend.setListeningMode(mode)
            if (mode == ListeningMode.OFF) {
                backend.stopListening()
            } else if (!sessionActive.value) {
                backend.startListening()?.let {
                    show(SettingsPage.SYSTEM, LumeFeedbackKind.ERROR, strings.get(R.string.settings_result_listening_failed))
                }
            }
        }
    }

    /** "Parar escuta agora": igual ao "Parar" da notificação (modo Desligada). */
    fun stopListeningNow() {
        scope.launch {
            backend.setListeningMode(ListeningMode.OFF)
            backend.stopListening()
            show(SettingsPage.SYSTEM, LumeFeedbackKind.SUCCESS, strings.get(R.string.settings_result_listening_stopped))
        }
    }

    companion object {
        const val MODEL_LIST_TIMEOUT_S = 10

        fun factory(initialPage: SettingsPage) = viewModelFactory {
            initializer {
                val app = checkNotNull(this[APPLICATION_KEY])
                SettingsViewModel(
                    backend = AndroidSettingsBackend(app.applicationContext),
                    strings = SettingsStrings { id, args -> app.getString(id, *args) },
                    initialPage = initialPage,
                )
            }
        }
    }
}

/** Implementação real: repositório, clientes do LiteLLM, prévia de voz e serviço de escuta. */
private class AndroidSettingsBackend(private val context: Context) : SettingsBackend {
    private val container = AppContainer.get(context)
    private val repository get() = container.settingsRepository
    private val listening = AndroidListeningService(context)

    override val cleartextPolicy: CleartextPolicy get() = container.cleartextPolicy
    override suspend fun read(): AppSettings = repository.read()
    override suspend fun saveConnection(baseUrl: String, model: String, systemPrompt: String, apiKey: String?) =
        repository.save(baseUrl = baseUrl, model = model, systemPrompt = systemPrompt, apiKey = apiKey)
    override suspend fun clearApiKey() = repository.clearApiKey()
    override suspend fun saveVoice(voice: VoiceSettings) {
        repository.saveVoice(voice)
        container.onVoiceSettingsChanged()
    }
    override suspend fun saveTranscription(mode: SttMode, model: String) = repository.saveTranscription(mode, model)
    override suspend fun saveAgent(settings: AgentSettings, lockedApiKey: String?, unlockedApiKey: String?) =
        repository.saveAgent(settings, lockedApiKey = lockedApiKey, unlockedApiKey = unlockedApiKey)
    override suspend fun clearAgentProfileKey(locked: Boolean) = repository.clearAgentProfileKey(locked = locked)

    override suspend fun testChat(config: LlmConfig): String? = try {
        container.chatClient.streamChat(config, listOf(ChatMessage(role = "user", content = TEST_PROMPT))).first().delta
    } catch (_: NoSuchElementException) {
        null
    }

    override suspend fun testTranscription(config: TranscriptionConfig) {
        container.transcriptionClient.transcribe(config, encodeWav16(FloatArray(STT_SAMPLE_RATE / 2)))
    }

    override suspend fun previewVoice(config: RemoteTtsConfig, text: String) = container.previewVoice(config, text)
    override fun stopVoicePreview() = container.stopVoicePreview()
    override suspend fun listModels(config: LlmConfig): ModelCatalogResult = container.modelCatalogClient.list(config)

    override suspend fun needsLocalNetwork(baseUrl: String): Boolean =
        withContext(Dispatchers.IO) { LocalNetwork.needsPermission(baseUrl) }

    override fun localNetworkGranted(): Boolean = Build.VERSION.SDK_INT < 37 ||
        ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_LOCAL_NETWORK) == PackageManager.PERMISSION_GRANTED

    override val listeningMode: Flow<ListeningMode> get() = repository.listeningMode
    override val sessionActive: Flow<Boolean>
        get() = container.assistantController.state.map { it.isSessionActive }

    override suspend fun setListeningMode(mode: ListeningMode) = repository.setListeningMode(mode)
    override fun startListening(): String? = listening.start()
    override fun stopListening() = listening.stop()

    companion object {
        private const val TEST_PROMPT = "Responda apenas: ok"
    }
}
