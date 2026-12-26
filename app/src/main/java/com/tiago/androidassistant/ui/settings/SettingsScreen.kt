package com.tiago.androidassistant.ui.settings

import android.Manifest
import android.content.ClipData
import android.content.ClipDescription
import android.content.ClipboardManager
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.PersistableBundle
import android.provider.Settings
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.lifecycle.viewmodel.compose.viewModel
import com.tiago.androidassistant.AppContainer
import com.tiago.androidassistant.R
import com.tiago.androidassistant.audio.AudioCapture
import com.tiago.androidassistant.data.ListeningMode
import com.tiago.androidassistant.data.SettingsFieldError
import com.tiago.androidassistant.data.SettingsValidator
import com.tiago.androidassistant.net.CleartextPolicy
import com.tiago.androidassistant.net.LocalNetwork
import com.tiago.androidassistant.service.AssistantService
import com.tiago.androidassistant.ui.designsystem.AppTheme
import com.tiago.androidassistant.ui.designsystem.AppearanceMode
import com.tiago.androidassistant.ui.designsystem.AppearanceSettings
import com.tiago.androidassistant.ui.designsystem.LumeActionFeedback
import com.tiago.androidassistant.ui.designsystem.LumeBackground
import com.tiago.androidassistant.ui.designsystem.LumeBadge
import com.tiago.androidassistant.ui.designsystem.LumeButton
import com.tiago.androidassistant.ui.designsystem.LumeButtonVariant
import com.tiago.androidassistant.ui.designsystem.LumeCard
import com.tiago.androidassistant.ui.designsystem.LumeConfirmDialog
import com.tiago.androidassistant.ui.designsystem.LumeExpandable
import com.tiago.androidassistant.ui.designsystem.LumeFeedbackLabels
import com.tiago.androidassistant.ui.designsystem.LumeGrid2
import com.tiago.androidassistant.ui.designsystem.LumeIcons
import com.tiago.androidassistant.ui.designsystem.LumeNote
import com.tiago.androidassistant.ui.designsystem.LumeRichText
import com.tiago.androidassistant.ui.designsystem.LumeSaveBar
import com.tiago.androidassistant.ui.designsystem.LumeSegment
import com.tiago.androidassistant.ui.designsystem.LumeSegmented
import com.tiago.androidassistant.ui.designsystem.LumeSettingsListDetail
import com.tiago.androidassistant.ui.designsystem.LumeSettingsPane
import com.tiago.androidassistant.ui.designsystem.LumeSettingsSection
import com.tiago.androidassistant.ui.designsystem.LumeText
import com.tiago.androidassistant.ui.designsystem.LumeTextAction
import com.tiago.androidassistant.ui.designsystem.LumeTextField
import com.tiago.androidassistant.ui.designsystem.LumeThemeCard
import com.tiago.androidassistant.ui.designsystem.LumeThemeId
import com.tiago.androidassistant.ui.designsystem.LumeTone
import com.tiago.androidassistant.voice.AssistantRole
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Configurações em hub + páginas (docs/design/configuracoes.md, ADR 0033): o hub com resumo e selo
 * por grupo, uma página por vez abaixo de `settingsWideWidth` e lista e detalhe lado a lado acima.
 * O rascunho de todas as páginas, a página aberta e o andamento das ações ficam no
 * [SettingsViewModel] (sobrevivem à rotação). [initialPage] vem da rota (ex.: abrir direto a Conexão).
 */
@Composable
fun SettingsScreen(
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
    initialPage: SettingsPage = SettingsPage.HUB,
    viewModel: SettingsViewModel = viewModel(factory = SettingsViewModel.factory(initialPage)),
) {
    val context = LocalContext.current
    val container = remember { AppContainer.get(context) }
    val form = viewModel.form
    val uiScope = rememberCoroutineScope()

    val appearance by container.settingsRepository.appearance.collectAsState(initial = AppearanceSettings())
    val listeningMode by viewModel.listeningMode.collectAsState()
    val listening by viewModel.sessionActive.collectAsState()
    val ignoringBattery = rememberIgnoringBatteryOptimizations()
    val isDefaultAssistant = rememberIsDefaultAssistant()
    val fallback = rememberPanelFallbackStatus()
    val roleSupported = remember { AssistantRole.isSupported(context) }

    // ACCESS_LOCAL_NETWORK do teste de conexão: o pedido e o "refazer o teste" ficam no rascunho
    // (o launcher é desta composição); uma rotação com o diálogo aberto não perde a resposta.
    val localNetworkLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {
        if (form.retestAfterLocalNetwork) {
            form.retestAfterLocalNetwork = false
            viewModel.testConnection(permissionAsked = true)
        }
    }
    LaunchedEffect(form.localNetworkRequested) {
        if (form.localNetworkRequested) {
            form.localNetworkRequested = false
            localNetworkLauncher.launch(Manifest.permission.ACCESS_LOCAL_NETWORK)
        }
    }

    // Modo de escuta: pede microfone (e notificação/rede local, opcionais) antes de ligar.
    val listenPermissions = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
        val mode = viewModel.pendingListeningMode ?: return@rememberLauncherForActivityResult
        viewModel.pendingListeningMode = null
        viewModel.applyListeningMode(mode, micGranted = AudioCapture.hasRecordPermission(context))
    }
    fun chooseListeningMode(mode: ListeningMode) {
        if (mode == ListeningMode.OFF) return viewModel.applyListeningMode(mode, micGranted = true)
        uiScope.launch {
            val needsLan = withContext(Dispatchers.IO) { LocalNetwork.needsPermission(container.settingsRepository.read().baseUrl) }
            val missing = AssistantService.missingPermissions(context, needsLan)
            if (missing.isEmpty()) {
                viewModel.applyListeningMode(mode, micGranted = true)
            } else {
                viewModel.pendingListeningMode = mode
                listenPermissions.launch(missing.toTypedArray())
            }
        }
    }

    fun openAppSettings() {
        runCatching {
            context.startActivity(
                Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", context.packageName, null))
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
            )
        }
    }

    fun openUrl(url: String) {
        runCatching { context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
    }

    val copiedText = stringResource(R.string.settings_feedback_copied)
    fun copyDetails(text: String) {
        val clipboard = context.getSystemService(ClipboardManager::class.java) ?: return
        val clip = ClipData.newPlainText(context.getString(R.string.settings_feedback_details), text).apply {
            // Por precaução (o texto nunca tem segredo): o teclado/sistema não mostra a prévia.
            description.extras = PersistableBundle().apply {
                putBoolean(if (Build.VERSION.SDK_INT >= 33) ClipDescription.EXTRA_IS_SENSITIVE else "android.content.extra.IS_SENSITIVE", true)
            }
        }
        clipboard.setPrimaryClip(clip)
        // Android 13+ confirma a cópia sozinho.
        if (Build.VERSION.SDK_INT < 33) Toast.makeText(context, copiedText, Toast.LENGTH_SHORT).show()
    }

    SettingsContent(
        viewModel = viewModel,
        appearance = appearance,
        system = SettingsSystemState(
            ignoringBattery = ignoringBattery,
            isDefaultAssistant = isDefaultAssistant,
            roleSupported = roleSupported,
            fullScreenBlocked = fallback.fullScreen == FallbackState.BLOCKED,
        ),
        listeningMode = listeningMode,
        listening = listening,
        callbacks = SettingsCallbacks(
            onChooseListeningMode = ::chooseListeningMode,
            onOpenAppSettings = ::openAppSettings,
            onOpenUrl = ::openUrl,
            onAppearanceMode = { mode -> uiScope.launch { container.settingsRepository.setAppearanceMode(mode) } },
            onTheme = { theme -> uiScope.launch { container.settingsRepository.setThemeId(theme) } },
            onCopyDetails = ::copyDetails,
        ),
        onBack = onBack,
        modifier = modifier,
    )
}

/** Estado do aparelho que o hub resume em Sistema e permissões (relido no `ON_RESUME`). */
data class SettingsSystemState(
    val ignoringBattery: Boolean = true,
    val isDefaultAssistant: Boolean = true,
    val roleSupported: Boolean = true,
    val fullScreenBlocked: Boolean = false,
)

/** Ações que dependem do Android (permissões, intents, clipboard), separadas para previews/testes. */
class SettingsCallbacks(
    val onChooseListeningMode: (ListeningMode) -> Unit = {},
    val onOpenAppSettings: () -> Unit = {},
    val onOpenUrl: (String) -> Unit = {},
    val onAppearanceMode: (AppearanceMode) -> Unit = {},
    val onTheme: (LumeThemeId) -> Unit = {},
    val onCopyDetails: (String) -> Unit = {},
)

/**
 * Configurações sem dependência do contêiner (o mesmo conteúdo no app, nas previews e nos testes de
 * UI): hub, páginas, rodapé, área de resultado, seletor e diálogo de saída.
 */
@Composable
fun SettingsContent(
    viewModel: SettingsViewModel,
    appearance: AppearanceSettings,
    system: SettingsSystemState,
    listeningMode: ListeningMode,
    listening: Boolean,
    callbacks: SettingsCallbacks,
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val form = viewModel.form
    val uiScope = rememberCoroutineScope()
    val previewText = stringResource(R.string.settings_voice_preview_text)
    val openConnectionLabel = stringResource(R.string.settings_open_connection)
    val feedbackLabels = LumeFeedbackLabels(
        details = stringResource(R.string.settings_feedback_details),
        detailsErrorDescription = stringResource(R.string.settings_feedback_details_error_cd),
        detailsResultDescription = stringResource(R.string.settings_feedback_details_result_cd),
        collapsed = stringResource(R.string.settings_feedback_collapsed),
        expanded = stringResource(R.string.settings_feedback_expanded),
        close = stringResource(R.string.settings_feedback_close),
        copy = stringResource(R.string.settings_feedback_copy),
    )
    val openAppSettings = callbacks.onOpenAppSettings
    val copyDetails = callbacks.onCopyDetails
    val ignoringBattery = system.ignoringBattery

    val status = SettingsHubStatus(
        connection = HubStatus.connection(form.baseUrl, viewModel.cleartextPolicy),
        host = HubStatus.host(form.baseUrl),
        model = form.model,
        hasStoredKey = form.hasStoredKey,
        voice = form.voice,
        sttMode = form.sttMode,
        agent = form.agentForm,
        listeningMode = listeningMode,
        warnings = HubStatus.systemWarnings(
            mode = listeningMode,
            ignoringBattery = system.ignoringBattery,
            roleSupported = system.roleSupported,
            isDefaultAssistant = system.isDefaultAssistant,
            fullScreenBlocked = system.fullScreenBlocked,
        ),
        appearance = appearance,
        dirty = SettingsPage.drafts.filter(form::isDirty).toSet(),
    )

    LumeBackground(modifier) {
        BoxWithConstraints(
            Modifier
                .fillMaxSize()
                .systemBarsPadding()
                .imePadding(),
        ) {
            val sizes = AppTheme.sizes
            val wide = maxWidth >= sizes.settingsWideWidth
            val compactHeight = maxHeight < sizes.compactHeight

            BackHandler(enabled = viewModel.picker == null) {
                if (viewModel.back(wide)) onBack()
            }

            val pageScroll = rememberScrollState()
            val actions = SettingsPageActions(
                viewModel = viewModel,
                onExit = { if (viewModel.back(wide = true)) onBack() },
                onChooseListeningMode = callbacks.onChooseListeningMode,
                onOpenAppSettings = callbacks.onOpenAppSettings,
                onOpenUrl = callbacks.onOpenUrl,
                onAppearanceMode = callbacks.onAppearanceMode,
                onTheme = callbacks.onTheme,
                previewText = previewText,
            )

            @Composable
            fun pagePane(target: SettingsPage, showBack: Boolean) {
                val pageFeedback = viewModel.feedback[target.owner]
                val savable = target.savable
                val feedbackView: @Composable (floating: Boolean) -> Unit = { floating ->
                    pageFeedback?.let { fb ->
                        LumeActionFeedback(
                            feedback = fb,
                            labels = feedbackLabels,
                            onDismiss = { viewModel.dismissFeedback(target) },
                            onAction = {
                                if (fb.actionLabel == openConnectionLabel) viewModel.open(SettingsPage.CONNECTION) else openAppSettings()
                            },
                            onCopyDetails = copyDetails,
                            onSummaryClick = if (target == SettingsPage.CONNECTION && (form.baseUrlError != null || form.modelError != null)) {
                                { uiScope.launch { pageScroll.animateScrollTo(0) } }
                            } else {
                                null
                            },
                            floating = floating,
                        )
                    }
                }
                LumeSettingsPane(
                    title = pageTitle(target),
                    backDescription = stringResource(R.string.action_back),
                    onBack = if (showBack) ({ if (viewModel.back(wide)) onBack() }) else null,
                    kicker = stringResource(if (target == SettingsPage.PROFILES) R.string.settings_profiles_kicker else R.string.settings_title),
                    scrollState = pageScroll,
                    trailing = if (savable && compactHeight) {
                        {
                            if (form.isDirty(target)) {
                                LumeBadge(stringResource(R.string.settings_badge_unsaved), LumeTone.TERTIARY, dot = true)
                                Spacer(Modifier.width(AppTheme.spacing.xs))
                            }
                            SaveButton(target, viewModel, compact = true)
                        }
                    } else {
                        null
                    },
                    bottomBar = if (savable && !compactHeight) {
                        {
                            LumeSaveBar(
                                unsavedHint = if (form.isDirty(target)) {
                                    stringResource(if (target == SettingsPage.PROFILES) R.string.settings_profiles_save_hint else R.string.settings_unsaved_hint)
                                } else {
                                    null
                                },
                                feedback = pageFeedback?.let { { feedbackView(false) } },
                            ) {
                                SaveButton(target, viewModel, compact = false, modifier = Modifier.weight(1f))
                                if (target == SettingsPage.CONNECTION) {
                                    LumeButton(
                                        stringResource(if (form.isTesting) R.string.settings_testing else R.string.settings_test_connection),
                                        { viewModel.testConnection() },
                                        variant = LumeButtonVariant.SOFT,
                                        enabled = !form.isSaving && !form.isTesting,
                                        modifier = Modifier.weight(1f),
                                    )
                                }
                            }
                        }
                    } else {
                        null
                    },
                    overlay = if (pageFeedback != null && (!savable || compactHeight)) {
                        {
                            Box(
                                Modifier
                                    .align(Alignment.BottomCenter)
                                    .padding(AppTheme.spacing.settingsH),
                            ) { feedbackView(true) }
                        }
                    } else {
                        null
                    },
                ) {
                    SettingsPageContent(target, status, form, actions, listening, ignoringBattery, compactHeight)
                    // Espaço para a mensagem flutuante não cobrir o fim da página.
                    if (pageFeedback != null && (!savable || compactHeight)) Spacer(Modifier.height(AppTheme.sizes.buttonHeight * 2))
                }
            }

            @Composable
            fun hubPane(selected: SettingsPage?) {
                LumeSettingsPane(
                    title = stringResource(R.string.settings_title),
                    backDescription = stringResource(R.string.action_back),
                    onBack = { if (viewModel.back(wide = true)) onBack() },
                    kicker = stringResource(R.string.settings_kicker),
                ) {
                    SettingsHubContent(status = status, selected = selected, onOpen = viewModel::open)
                }
            }

            val page = viewModel.page
            if (wide) {
                val detail = if (page == SettingsPage.HUB) SettingsPage.CONNECTION else page
                LumeSettingsListDetail(
                    list = { hubPane(selected = detail.hubRow) },
                    detail = { pagePane(detail, showBack = detail == SettingsPage.PROFILES) },
                )
            } else if (page == SettingsPage.HUB) {
                hubPane(selected = null)
            } else {
                pagePane(page, showBack = true)
            }
        }

        viewModel.picker?.let { picker ->
            ModelPickerSheet(picker, viewModel, feedbackLabels, copyDetails)
        }

        if (viewModel.confirmExit) {
            val names = form.dirtyPages.map { pageTitle(it) }
            LumeConfirmDialog(
                title = stringResource(R.string.settings_discard_title),
                body = stringResource(R.string.settings_discard_body, names.joinToString(stringResource(R.string.settings_list_separator))),
                onDismiss = { viewModel.confirmExit = false },
            ) {
                LumeButton(stringResource(R.string.settings_discard_save_all), { viewModel.saveAll(onBack) }, modifier = Modifier.fillMaxWidth())
                LumeButton(
                    stringResource(R.string.settings_discard_discard),
                    {
                        viewModel.discardAndExit()
                        onBack()
                    },
                    variant = LumeButtonVariant.DANGER,
                    modifier = Modifier.fillMaxWidth(),
                )
                LumeButton(
                    stringResource(R.string.settings_discard_keep),
                    { viewModel.confirmExit = false },
                    variant = LumeButtonVariant.MUTE,
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        }
    }
}

/** Salvar da página (rodapé ou barra do título em altura compacta); desabilitado sem mudanças. */
@Composable
private fun SaveButton(page: SettingsPage, viewModel: SettingsViewModel, compact: Boolean, modifier: Modifier = Modifier) {
    val form = viewModel.form
    val busy = when (page.owner) {
        SettingsPage.CONNECTION -> form.isSaving || form.isTesting
        SettingsPage.VOICE -> form.isSavingVoice || form.sttTesting
        else -> form.agentForm.busy
    }
    LumeButton(
        stringResource(R.string.settings_save),
        {
            when (page.owner) {
                SettingsPage.CONNECTION -> viewModel.saveConnection()
                SettingsPage.VOICE -> viewModel.saveVoice()
                else -> viewModel.saveAgent()
            }
        },
        enabled = !busy && form.isDirty(page),
        compact = compact,
        modifier = modifier,
    )
}

@Composable
internal fun pageTitle(page: SettingsPage): String = stringResource(
    when (page) {
        SettingsPage.HUB -> R.string.settings_title
        SettingsPage.CONNECTION -> R.string.settings_page_connection
        SettingsPage.VOICE -> R.string.settings_page_voice
        SettingsPage.AGENT -> R.string.settings_page_agent
        SettingsPage.PROFILES -> R.string.settings_page_profiles
        SettingsPage.SYSTEM -> R.string.settings_page_system
        SettingsPage.APPEARANCE -> R.string.settings_page_appearance
        SettingsPage.ABOUT -> R.string.settings_page_about
    },
)

/** Estado do formulário de conexão (sem estado próprio, para previews). */
data class ConnectionForm(
    val baseUrl: String = "",
    val apiKey: String = "",
    val systemPrompt: String = "",
    val hasStoredKey: Boolean = false,
    val baseUrlError: SettingsFieldError? = null,
    val busy: Boolean = false,
    /** Aviso não bloqueante da URL base (ex.: http:// aceito só no build de debug). */
    val baseUrlWarning: String? = null,
)

/**
 * Página Conexão: **Servidor LiteLLM** (URL base, modelo pelo seletor [modelField], API key) e
 * **Avançado** recolhido com o prompt do sistema. Salvar e Testar ficam no rodapé da página.
 */
@Composable
fun ConnectionCard(
    form: ConnectionForm,
    onBaseUrl: (String) -> Unit,
    onApiKey: (String) -> Unit,
    onSystemPrompt: (String) -> Unit,
    onRemoveKey: () -> Unit,
    modifier: Modifier = Modifier,
    modelField: @Composable () -> Unit = {},
) {
    Column(modifier, verticalArrangement = Arrangement.spacedBy(AppTheme.spacing.md)) {
        LumeText(stringResource(R.string.settings_connection_intro), AppTheme.typography.bodySmall, color = AppTheme.colors.muted, modifier = Modifier.padding(horizontal = AppTheme.spacing.xxs))
        LumeCard {
            Column(verticalArrangement = Arrangement.spacedBy(AppTheme.spacing.md)) {
                LumeText(stringResource(R.string.settings_section_server), AppTheme.typography.titleMedium)
                LumeTextField(
                    value = form.baseUrl,
                    onValueChange = onBaseUrl,
                    label = stringResource(R.string.settings_base_url_label),
                    placeholder = stringResource(R.string.settings_base_url_hint),
                    isError = form.baseUrlError != null,
                    supporting = fieldErrorText(form.baseUrlError) ?: form.baseUrlWarning,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri, autoCorrectEnabled = false),
                )
                modelField()
                Column {
                    LumeTextField(
                        value = form.apiKey,
                        onValueChange = onApiKey,
                        label = stringResource(R.string.settings_api_key_label),
                        visualTransformation = PasswordVisualTransformation(),
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password, autoCorrectEnabled = false),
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
            }
        }
        LumeCard {
            LumeExpandable(stringResource(R.string.settings_section_advanced) + " · " + stringResource(R.string.settings_advanced_prompt).lowercase()) {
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
            }
        }
        LumeNote(stringResource(R.string.settings_connection_used_note), icon = LumeIcons.Link)
    }
}

/** Aparência: modo (Sistema/Claro/Escuro) + 4 temas; aplica na hora, sem "Salvar" (Q6: sem a prévia). */
@Composable
fun AppearanceSection(
    appearance: AppearanceSettings,
    onMode: (AppearanceMode) -> Unit,
    onTheme: (LumeThemeId) -> Unit,
    modifier: Modifier = Modifier,
) {
    val modes = AppearanceMode.entries
    Column(modifier, verticalArrangement = Arrangement.spacedBy(AppTheme.spacing.section)) {
        LumeSettingsSection(stringResource(R.string.settings_appearance_mode_title)) {
            LumeCard {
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
internal fun fieldErrorText(error: SettingsFieldError?): String? = when (error) {
    null -> null
    SettingsFieldError.REQUIRED -> stringResource(R.string.settings_error_required)
    SettingsFieldError.INVALID_URL -> stringResource(R.string.settings_error_invalid_url)
    SettingsFieldError.CLEARTEXT_NOT_ALLOWED -> stringResource(R.string.settings_error_https_required)
}

/** Ações das páginas (para a composição não depender do contêiner). */
class SettingsPageActions(
    val viewModel: SettingsViewModel,
    val onExit: () -> Unit,
    val onChooseListeningMode: (ListeningMode) -> Unit,
    val onOpenAppSettings: () -> Unit,
    val onOpenUrl: (String) -> Unit,
    val onAppearanceMode: (AppearanceMode) -> Unit,
    val onTheme: (LumeThemeId) -> Unit,
    val previewText: String,
)

/** O que o hub resume de cada página. */
data class SettingsHubStatus(
    val connection: ConnectionStatus,
    val host: String?,
    val model: String,
    val hasStoredKey: Boolean,
    val voice: com.tiago.androidassistant.data.VoiceSettings,
    val sttMode: com.tiago.androidassistant.data.SttMode,
    val agent: AgentForm,
    val listeningMode: ListeningMode,
    val warnings: List<SystemWarning>,
    val appearance: AppearanceSettings,
    val dirty: Set<SettingsPage>,
)
