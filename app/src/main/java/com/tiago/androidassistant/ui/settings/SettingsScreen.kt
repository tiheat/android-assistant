package com.tiago.androidassistant.ui.settings

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import com.tiago.androidassistant.ui.designsystem.AppTheme
import com.tiago.androidassistant.ui.designsystem.AppearanceMode
import com.tiago.androidassistant.ui.designsystem.AppearanceSettings
import com.tiago.androidassistant.ui.designsystem.LumeActionRow
import com.tiago.androidassistant.ui.designsystem.LumeBadge
import com.tiago.androidassistant.ui.designsystem.LumeButton
import com.tiago.androidassistant.ui.designsystem.LumeButtonVariant
import com.tiago.androidassistant.ui.designsystem.LumeCard
import com.tiago.androidassistant.ui.designsystem.LumeGrid2
import com.tiago.androidassistant.ui.designsystem.LumeIcons
import com.tiago.androidassistant.ui.designsystem.LumeNote
import com.tiago.androidassistant.ui.designsystem.LumeNotice
import com.tiago.androidassistant.ui.designsystem.LumeOrb
import com.tiago.androidassistant.ui.designsystem.LumeOrbPhase
import com.tiago.androidassistant.ui.designsystem.LumeRichText
import com.tiago.androidassistant.ui.designsystem.LumeSegment
import com.tiago.androidassistant.ui.designsystem.LumeSegmented
import com.tiago.androidassistant.ui.designsystem.LumeSettingsScaffold
import com.tiago.androidassistant.ui.designsystem.LumeSettingsSection
import com.tiago.androidassistant.ui.designsystem.LumeText
import com.tiago.androidassistant.ui.designsystem.LumeTextAction
import com.tiago.androidassistant.ui.designsystem.LumeTextField
import com.tiago.androidassistant.ui.designsystem.LumeThemeCard
import com.tiago.androidassistant.ui.designsystem.LumeThemeId
import com.tiago.androidassistant.ui.designsystem.LumeTone
import com.tiago.androidassistant.AppContainer
import com.tiago.androidassistant.R
import com.tiago.androidassistant.audio.tts.remoteTtsUserMessage
import com.tiago.androidassistant.agent.AgentMode
import com.tiago.androidassistant.data.AgentSettings
import com.tiago.androidassistant.data.AppSettings
import com.tiago.androidassistant.data.SettingsFieldError
import com.tiago.androidassistant.data.TtsEngine
import com.tiago.androidassistant.data.VoiceSettings
import com.tiago.androidassistant.data.remoteTtsConfig
import com.tiago.androidassistant.audio.stt.DEFAULT_REMOTE_STT_MODEL
import com.tiago.androidassistant.audio.stt.STT_SAMPLE_RATE
import com.tiago.androidassistant.audio.stt.TranscriptionConfig
import com.tiago.androidassistant.audio.stt.encodeWav16
import com.tiago.androidassistant.data.SttMode
import com.tiago.androidassistant.data.SettingsValidator
import com.tiago.androidassistant.llm.ChatMessage
import android.Manifest
import android.content.pm.PackageManager
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.content.ContextCompat
import com.tiago.androidassistant.net.CleartextPolicy
import com.tiago.androidassistant.net.LocalNetwork
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import com.tiago.androidassistant.llm.LlmConfig
import com.tiago.androidassistant.llm.LlmException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeout

private const val TEST_TIMEOUT_MS = 30_000L
private const val TEST_PROMPT = "Responda apenas: ok"

data class Feedback(val text: String, val isError: Boolean)

@Composable
fun SettingsScreen(
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val container = remember { AppContainer.get(context) }
    val cleartextPolicy = remember(container) { container.cleartextPolicy }
    val scope = rememberCoroutineScope()

    var baseUrl by remember { mutableStateOf("") }
    var model by remember { mutableStateOf("") }
    var systemPrompt by remember { mutableStateOf("") }
    var apiKeyInput by remember { mutableStateOf("") }
    var hasStoredKey by remember { mutableStateOf(false) }

    var baseUrlError by remember { mutableStateOf<SettingsFieldError?>(null) }
    var modelError by remember { mutableStateOf<SettingsFieldError?>(null) }
    var isSaving by remember { mutableStateOf(false) }
    var isTesting by remember { mutableStateOf(false) }
    var feedback by remember { mutableStateOf<Feedback?>(null) }

    var voice by remember { mutableStateOf(VoiceSettings()) }
    var voiceFeedback by remember { mutableStateOf<Feedback?>(null) }
    var isSavingVoice by remember { mutableStateOf(false) }
    var previewJob by remember { mutableStateOf<Job?>(null) }
    var sttMode by remember { mutableStateOf(SttMode.ON_DEVICE) }
    var sttModel by remember { mutableStateOf(DEFAULT_REMOTE_STT_MODEL) }
    var sttBusy by remember { mutableStateOf(false) }
    var sttTesting by remember { mutableStateOf(false) }
    var sttFeedback by remember { mutableStateOf<Feedback?>(null) }
    var agentForm by remember { mutableStateOf(AgentForm()) }

    LaunchedEffect(Unit) {
        val saved = container.settingsRepository.read()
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
    }

    fun validateFields(): Boolean {
        baseUrlError = SettingsValidator.validateBaseUrl(baseUrl, cleartextPolicy)
        modelError = SettingsValidator.validateModel(model)
        return baseUrlError == null && modelError == null
    }

    fun saveSettings() {
        if (isSaving || isTesting) return
        feedback = null
        if (!validateFields()) return
        scope.launch {
            isSaving = true
            try {
                val newKey = apiKeyInput.takeIf { it.isNotBlank() }
                container.settingsRepository.save(
                    baseUrl = baseUrl,
                    model = model,
                    systemPrompt = systemPrompt,
                    apiKey = newKey,
                )
                hasStoredKey = container.settingsRepository.read().hasApiKey
                if (newKey != null) apiKeyInput = ""
                feedback = Feedback(context.getString(R.string.settings_saved), isError = false)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                feedback = Feedback(e.message ?: e.javaClass.simpleName, isError = true)
            } finally {
                isSaving = false
            }
        }
    }

    // Android 17+: LAN (inclusive nome DNS que resolve para ela) exige ACCESS_LOCAL_NETWORK.
    var afterLocalNetworkRequest by remember { mutableStateOf<(() -> Unit)?>(null) }
    val localNetworkLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission(),
    ) {
        afterLocalNetworkRequest?.invoke()
        afterLocalNetworkRequest = null
    }

    fun localNetworkGranted() = Build.VERSION.SDK_INT < 37 ||
        ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_LOCAL_NETWORK) ==
        PackageManager.PERMISSION_GRANTED

    suspend fun connectionFailureMessage(e: Throwable): String {
        val blocked = (e is LlmException.Timeout || e is LlmException.Network) &&
            !localNetworkGranted() && withContext(Dispatchers.IO) { LocalNetwork.needsPermission(baseUrl) }
        return if (blocked) context.getString(R.string.settings_test_local_network_denied) else settingsErrorMessage(e)
    }

    fun testConnection(permissionAsked: Boolean = false) {
        if (isSaving || isTesting) return
        feedback = null
        if (!validateFields()) return
        scope.launch {
            isTesting = true
            try {
                if (!permissionAsked && !localNetworkGranted() &&
                    withContext(Dispatchers.IO) { LocalNetwork.needsPermission(baseUrl) }
                ) {
                    // Pede a permissão e refaz o teste com a resposta (concedida ou não).
                    afterLocalNetworkRequest = { testConnection(permissionAsked = true) }
                    isTesting = false
                    localNetworkLauncher.launch(Manifest.permission.ACCESS_LOCAL_NETWORK)
                    return@launch
                }
                val storedKey = container.settingsRepository.read().apiKey
                val key = apiKeyInput.trim().ifEmpty { storedKey }
                val config = LlmConfig(
                    baseUrl = baseUrl.trim(),
                    model = model.trim(),
                    apiKey = key.ifEmpty { null },
                )
                val firstChunk = try {
                    withTimeout(TEST_TIMEOUT_MS) {
                        container.chatClient
                            .streamChat(config, listOf(ChatMessage(role = "user", content = TEST_PROMPT)))
                            .first()
                    }
                } catch (e: NoSuchElementException) {
                    null
                }
                feedback = if (firstChunk != null) {
                    Feedback(
                        context.getString(
                            R.string.settings_test_success,
                            firstChunk.delta.trim().take(60),
                        ),
                        isError = false,
                    )
                } else {
                    Feedback(context.getString(R.string.settings_test_empty_response), isError = false)
                }
            } catch (e: TimeoutCancellationException) {
                feedback = Feedback(connectionFailureMessage(LlmException.Timeout()), isError = true)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                feedback = Feedback(connectionFailureMessage(e), isError = true)
            } finally {
                isTesting = false
            }
        }
    }

    fun saveVoice() {
        if (isSavingVoice) return
        voiceFeedback = null
        scope.launch {
            isSavingVoice = true
            try {
                container.settingsRepository.saveVoice(voice)
                container.onVoiceSettingsChanged()
                voiceFeedback = Feedback(context.getString(R.string.settings_voice_saved), isError = false)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                voiceFeedback = Feedback(settingsErrorMessage(e), isError = true)
            } finally {
                isSavingVoice = false
            }
        }
    }

    fun saveTranscription() {
        if (sttBusy) return
        sttFeedback = null
        scope.launch {
            sttBusy = true
            try {
                container.settingsRepository.saveTranscription(sttMode, sttModel)
                sttModel = container.settingsRepository.read().sttModel
                sttFeedback = Feedback(context.getString(R.string.settings_stt_saved), isError = false)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                sttFeedback = Feedback(e.message ?: e.javaClass.simpleName, isError = true)
            } finally {
                sttBusy = false
            }
        }
    }

    /** Toca a voz da tela (sem salvar) com a URL/chave atuais de Conexão; tocar de novo para. */
    fun previewVoice() {
        previewJob?.let { job ->
            job.cancel()
            container.stopVoicePreview()
            return
        }
        voiceFeedback = null
        previewJob = scope.launch {
            try {
                val storedKey = container.settingsRepository.read().apiKey
                val key = apiKeyInput.trim().ifEmpty { storedKey }
                val config = AppSettings(
                    baseUrl = baseUrl,
                    model = model,
                    apiKey = key,
                    voice = voice.copy(engine = TtsEngine.LITELLM),
                ).remoteTtsConfig(cleartextPolicy)
                if (config == null) {
                    voiceFeedback = Feedback(context.getString(R.string.settings_voice_preview_needs_url), isError = true)
                } else {
                    container.previewVoice(config, context.getString(R.string.settings_voice_preview_text))
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                voiceFeedback = Feedback(
                    context.getString(R.string.settings_voice_preview_failed, remoteTtsUserMessage(e).resolve(context)),
                    isError = true,
                )
            } finally {
                previewJob = null
            }
        }
    }

    /**
     * Meio segundo de silêncio no endpoint de áudio com a URL base e a chave da Conexão (mesmo
     * que ainda não salvas): valida URL (HTTPS em release), chave e se o modelo aceita áudio.
     */
    fun testTranscription() {
        if (sttBusy) return
        sttFeedback = null
        val urlError = SettingsValidator.validateBaseUrl(baseUrl, cleartextPolicy)
        if (urlError != null) {
            baseUrlError = urlError
            sttFeedback = Feedback(
                context.getString(
                    if (urlError == SettingsFieldError.CLEARTEXT_NOT_ALLOWED) {
                        R.string.settings_error_https_required
                    } else {
                        R.string.settings_error_invalid_url
                    },
                ),
                isError = true,
            )
            return
        }
        scope.launch {
            sttBusy = true
            sttTesting = true
            try {
                val storedKey = container.settingsRepository.read().apiKey
                val key = apiKeyInput.trim().ifEmpty { storedKey }
                val audioModel = sttModel.trim().ifEmpty { DEFAULT_REMOTE_STT_MODEL }
                val config = TranscriptionConfig(
                    baseUrl = baseUrl.trim(),
                    model = audioModel,
                    apiKey = key.ifEmpty { null },
                )
                withTimeout(TEST_TIMEOUT_MS) {
                    container.transcriptionClient.transcribe(config, encodeWav16(FloatArray(STT_SAMPLE_RATE / 2)))
                }
                sttFeedback = Feedback(context.getString(R.string.settings_stt_test_success, audioModel), isError = false)
            } catch (e: TimeoutCancellationException) {
                sttFeedback = Feedback(LlmException.Timeout().message.orEmpty(), isError = true)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                sttFeedback = Feedback(settingsErrorMessage(e), isError = true)
            } finally {
                sttBusy = false
                sttTesting = false
            }
        }
    }

    fun saveAgent() {
        if (agentForm.busy) return
        val form = agentForm
        agentForm = form.copy(busy = true, feedback = null)
        scope.launch {
            agentForm = try {
                container.settingsRepository.saveAgent(
                    form.toSettings(),
                    lockedApiKey = form.lockedProfile.apiKey.takeIf { it.isNotBlank() },
                    unlockedApiKey = form.unlockedProfile.apiKey.takeIf { it.isNotBlank() },
                )
                AgentForm.from(container.settingsRepository.read().agent)
                    .copy(feedback = Feedback(context.getString(R.string.settings_agent_saved), isError = false))
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                form.copy(busy = false, feedback = Feedback(settingsErrorMessage(e), isError = true))
            }
        }
    }

    fun removeAgentProfileKey(mode: AgentMode) {
        if (agentForm.busy) return
        scope.launch {
            try {
                container.settingsRepository.clearAgentProfileKey(locked = mode == AgentMode.LOCKED)
                val saved = container.settingsRepository.read().agent
                agentForm = agentForm.copy(
                    lockedProfile = agentForm.lockedProfile.copy(hasStoredKey = saved.lockedProfile.hasApiKey, apiKey = ""),
                    unlockedProfile = agentForm.unlockedProfile.copy(hasStoredKey = saved.unlockedProfile.hasApiKey, apiKey = ""),
                    feedback = Feedback(context.getString(R.string.settings_key_removed), isError = false),
                )
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                agentForm = agentForm.copy(feedback = Feedback(settingsErrorMessage(e), isError = true))
            }
        }
    }

    DisposableEffect(Unit) {
        onDispose { container.stopVoicePreview() }
    }

    fun removeStoredKey() {
        if (isSaving || isTesting) return
        feedback = null
        scope.launch {
            try {
                container.settingsRepository.clearApiKey()
                hasStoredKey = false
                apiKeyInput = ""
                feedback = Feedback(context.getString(R.string.settings_key_removed), isError = false)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                feedback = Feedback(e.message ?: e.javaClass.simpleName, isError = true)
            }
        }
    }

    val appearance by container.settingsRepository.appearance.collectAsState(initial = AppearanceSettings())

    LumeSettingsScaffold(
        title = stringResource(R.string.settings_title),
        backDescription = stringResource(R.string.action_back),
        onBack = onBack,
        kicker = stringResource(R.string.settings_kicker),
        modifier = modifier,
    ) {
        AppearanceSection(
            appearance = appearance,
            onMode = { mode -> scope.launch { container.settingsRepository.setAppearanceMode(mode) } },
            onTheme = { theme -> scope.launch { container.settingsRepository.setThemeId(theme) } },
        )

        LumeSettingsSection(stringResource(R.string.settings_section_system)) {
            AssistantRoleSection()
            PanelFallbackSection()
        }

        LumeSettingsSection(stringResource(R.string.settings_section_listening)) {
            AlwaysListeningSection()
        }

        VoiceSettingsSection(
            form = VoiceForm(
                voice = voice,
                busy = isSavingVoice,
                previewing = previewJob != null,
                feedback = voiceFeedback,
            ),
            onChange = {
                voice = it
                voiceFeedback = null
            },
            onSave = ::saveVoice,
            onPreview = ::previewVoice,
        )

        LumeSettingsSection(stringResource(R.string.settings_section_transcription)) {
            TranscriptionCard(
                form = TranscriptionForm(
                    mode = sttMode,
                    model = sttModel,
                    busy = sttBusy,
                    testing = sttTesting,
                    feedback = sttFeedback,
                ),
                onMode = {
                    sttMode = it
                    sttFeedback = null
                },
                onModel = { sttModel = it },
                onSave = ::saveTranscription,
                onTest = ::testTranscription,
            )
        }

        LumeSettingsSection(stringResource(R.string.settings_section_connection)) {
            ConnectionCard(
                form = ConnectionForm(
                    baseUrl = baseUrl,
                    model = model,
                    apiKey = apiKeyInput,
                    systemPrompt = systemPrompt,
                    hasStoredKey = hasStoredKey,
                    baseUrlError = baseUrlError,
                    modelError = modelError,
                    busy = isSaving || isTesting,
                    testing = isTesting,
                    feedback = feedback,
                    baseUrlWarning = if (ConnectionWarnings.showCleartextWarning(baseUrl, cleartextPolicy)) {
                        stringResource(R.string.settings_warning_cleartext_debug)
                    } else {
                        null
                    },
                ),
                onBaseUrl = {
                    baseUrl = it
                    baseUrlError = null
                },
                onModel = {
                    model = it
                    modelError = null
                },
                onApiKey = { apiKeyInput = it },
                onSystemPrompt = { systemPrompt = it },
                onRemoveKey = ::removeStoredKey,
                onSave = ::saveSettings,
                onTest = { testConnection() },
            )
        }

        LumeSettingsSection(stringResource(R.string.settings_section_agent)) {
            AgentSettingsSection(
                form = agentForm,
                onChange = { agentForm = it },
                onRemoveProfileKey = ::removeAgentProfileKey,
                onSave = ::saveAgent,
            )
        }
    }
}

/** Estado do formulário de conexão (sem estado próprio, para previews). */
data class ConnectionForm(
    val baseUrl: String = "",
    val model: String = "",
    val apiKey: String = "",
    val systemPrompt: String = "",
    val hasStoredKey: Boolean = false,
    val baseUrlError: SettingsFieldError? = null,
    val modelError: SettingsFieldError? = null,
    val busy: Boolean = false,
    val testing: Boolean = false,
    val feedback: Feedback? = null,
    /** Aviso não bloqueante da URL base (ex.: http:// aceito só no build de debug). */
    val baseUrlWarning: String? = null,
)

@Composable
fun ConnectionCard(
    form: ConnectionForm,
    onBaseUrl: (String) -> Unit,
    onModel: (String) -> Unit,
    onApiKey: (String) -> Unit,
    onSystemPrompt: (String) -> Unit,
    onRemoveKey: () -> Unit,
    onSave: () -> Unit,
    onTest: () -> Unit,
    modifier: Modifier = Modifier,
) {
    LumeCard(modifier = modifier) {
        Column(verticalArrangement = Arrangement.spacedBy(AppTheme.spacing.md)) {
            LumeText(stringResource(R.string.settings_connection_title), AppTheme.typography.titleMedium)
            LumeTextField(
                value = form.baseUrl,
                onValueChange = onBaseUrl,
                label = stringResource(R.string.settings_base_url_label),
                placeholder = stringResource(R.string.settings_base_url_hint),
                isError = form.baseUrlError != null,
                supporting = fieldErrorText(form.baseUrlError) ?: form.baseUrlWarning,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri),
            )
            LumeTextField(
                value = form.model,
                onValueChange = onModel,
                label = stringResource(R.string.settings_model_label),
                placeholder = stringResource(R.string.settings_model_hint),
                isError = form.modelError != null,
                supporting = fieldErrorText(form.modelError) ?: stringResource(R.string.settings_model_supporting),
            )
            Column {
                LumeTextField(
                    value = form.apiKey,
                    onValueChange = onApiKey,
                    label = stringResource(R.string.settings_api_key_label),
                    visualTransformation = PasswordVisualTransformation(),
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                    supporting = stringResource(
                        if (form.hasStoredKey) R.string.settings_api_key_hint_saved else R.string.settings_api_key_hint_empty,
                    ),
                    trailingLabel = if (form.hasStoredKey) {
                        { LumeBadge(stringResource(R.string.settings_api_key_saved_badge), LumeTone.SUCCESS) }
                    } else {
                        null
                    },
                )
                if (form.hasStoredKey) {
                    LumeTextAction(
                        stringResource(R.string.settings_remove_key),
                        onRemoveKey,
                        color = AppTheme.colors.error,
                        enabled = !form.busy,
                    )
                }
            }
            LumeTextField(
                value = form.systemPrompt,
                onValueChange = onSystemPrompt,
                label = stringResource(R.string.settings_system_prompt_label),
                placeholder = stringResource(R.string.settings_system_prompt_hint),
                singleLine = false,
                minLines = 2,
                maxLines = 5,
                trailingLabel = { LumeText(stringResource(R.string.settings_system_prompt_optional), AppTheme.typography.bodySmall, color = AppTheme.colors.muted) },
            )
            form.feedback?.let { result ->
                LumeNotice(text = result.text, tone = if (result.isError) LumeTone.ERROR else LumeTone.SUCCESS)
            }
            LumeActionRow {
                LumeButton(
                    stringResource(R.string.settings_save),
                    onSave,
                    enabled = !form.busy,
                    modifier = Modifier.weight(1f),
                )
                LumeButton(
                    stringResource(if (form.testing) R.string.settings_testing else R.string.settings_test_connection),
                    onTest,
                    variant = LumeButtonVariant.SOFT,
                    enabled = !form.busy,
                    modifier = Modifier.weight(1f),
                )
            }
        }
    }
}

/** Aparência: modo (Sistema/Claro/Escuro) + 4 temas + prévia; aplica na hora, sem "Salvar". */
@Composable
fun AppearanceSection(
    appearance: AppearanceSettings,
    onMode: (AppearanceMode) -> Unit,
    onTheme: (LumeThemeId) -> Unit,
    modifier: Modifier = Modifier,
) {
    val modes = AppearanceMode.entries
    Column(modifier, verticalArrangement = Arrangement.spacedBy(AppTheme.spacing.section)) {
        LumeSettingsSection(stringResource(R.string.settings_section_appearance)) {
            LumeCard {
                LumeText(stringResource(R.string.settings_appearance_mode_title), AppTheme.typography.titleMedium)
                Spacer(Modifier.height(AppTheme.spacing.md))
                LumeSegmented(
                    options = listOf(
                        LumeSegment(stringResource(R.string.settings_appearance_system), LumeIcons.Contrast),
                        LumeSegment(stringResource(R.string.settings_appearance_light), LumeIcons.Sun),
                        LumeSegment(stringResource(R.string.settings_appearance_dark), LumeIcons.Moon),
                    ),
                    selectedIndex = modes.indexOf(appearance.mode),
                    onSelect = { onMode(modes[it]) },
                )
                Spacer(Modifier.height(AppTheme.spacing.sm))
                LumeRichText(
                    when (appearance.mode) {
                        AppearanceMode.SYSTEM -> stringResource(
                            R.string.settings_appearance_system_hint,
                            stringResource(if (AppTheme.isDark) R.string.settings_appearance_now_dark else R.string.settings_appearance_now_light),
                        )
                        AppearanceMode.LIGHT -> stringResource(R.string.settings_appearance_light_hint)
                        AppearanceMode.DARK -> stringResource(R.string.settings_appearance_dark_hint)
                    },
                    AppTheme.typography.bodySmall,
                )
            }
        }
        LumeSettingsSection(stringResource(R.string.settings_section_theme)) {
            LumeCard {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    LumeText(stringResource(R.string.settings_theme_title), AppTheme.typography.titleMedium, modifier = Modifier.weight(1f))
                    LumeBadge(stringResource(R.string.settings_theme_count), LumeTone.NEUTRAL)
                }
                Spacer(Modifier.height(AppTheme.spacing.md))
                LumeGrid2(LumeThemeId.entries) { id, cellModifier ->
                    LumeThemeCard(
                        themeId = id,
                        name = themeName(id),
                        selected = id == appearance.themeId,
                        onClick = { onTheme(id) },
                        modifier = cellModifier,
                    )
                }
                Spacer(Modifier.height(AppTheme.spacing.sm))
                LumeText(stringResource(R.string.settings_theme_hint), AppTheme.typography.bodySmall, color = AppTheme.colors.muted)
            }
            LumeNote(stringResource(R.string.settings_appearance_saved_hint))
        }
        LumeSettingsSection(stringResource(R.string.settings_section_preview)) {
            LumeCard {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    LumeOrb(LumeOrbPhase.LISTEN, AppTheme.sizes.orbPreview, ringed = false, showFace = false, animate = false)
                    Spacer(Modifier.width(AppTheme.spacing.md))
                    Column(Modifier.weight(1f)) {
                        LumeText(stringResource(R.string.settings_preview_title), AppTheme.typography.titleMedium)
                        LumeText(stringResource(R.string.settings_preview_body), AppTheme.typography.bodySmall, color = AppTheme.colors.muted)
                    }
                }
                Spacer(Modifier.height(AppTheme.spacing.sm))
                Row(horizontalArrangement = Arrangement.spacedBy(AppTheme.spacing.xs)) {
                    LumeBadge(stringResource(R.string.settings_preview_primary), LumeTone.PRIMARY)
                    LumeBadge(stringResource(R.string.settings_preview_secondary), LumeTone.SECONDARY)
                    LumeBadge(stringResource(R.string.settings_preview_tertiary), LumeTone.TERTIARY)
                }
            }
        }
    }
}

@Composable
fun themeName(id: LumeThemeId): String = stringResource(
    when (id) {
        LumeThemeId.CREME -> R.string.settings_theme_creme
        LumeThemeId.MARE -> R.string.settings_theme_mare
        LumeThemeId.LAVANDA -> R.string.settings_theme_lavanda
        LumeThemeId.FLORESTA -> R.string.settings_theme_floresta
    },
)

/** Avisos não bloqueantes do formulário de conexão (puro, testável na JVM). */
object ConnectionWarnings {
    /** Build de debug aceita http:// (ADR 0014), mas avisa que vai sem criptografia. */
    fun showCleartextWarning(baseUrl: String, policy: CleartextPolicy): Boolean =
        policy.allowCleartext && SettingsValidator.isCleartext(baseUrl)
}

@Composable
private fun fieldErrorText(error: SettingsFieldError?): String? = when (error) {
    null -> null
    SettingsFieldError.REQUIRED -> stringResource(R.string.settings_error_required)
    SettingsFieldError.INVALID_URL -> stringResource(R.string.settings_error_invalid_url)
    SettingsFieldError.CLEARTEXT_NOT_ALLOWED -> stringResource(R.string.settings_error_https_required)
}
