package com.tiago.androidassistant.ui.settings

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import com.tiago.androidassistant.BuildConfig
import com.tiago.androidassistant.R
import com.tiago.androidassistant.audio.stt.DEFAULT_REMOTE_STT_MODEL
import com.tiago.androidassistant.data.ListeningMode
import com.tiago.androidassistant.data.SttMode
import com.tiago.androidassistant.data.TtsEngine
import com.tiago.androidassistant.data.VoicePresets
import com.tiago.androidassistant.llm.ModelCategory
import com.tiago.androidassistant.llm.ServerModel
import com.tiago.androidassistant.llm.filterModels
import com.tiago.androidassistant.ui.designsystem.AppTheme
import com.tiago.androidassistant.ui.designsystem.AppearanceMode
import com.tiago.androidassistant.ui.designsystem.LumeActionFeedback
import com.tiago.androidassistant.ui.designsystem.LumeBadge
import com.tiago.androidassistant.ui.designsystem.LumeBadgeSpec
import com.tiago.androidassistant.ui.designsystem.LumeButton
import com.tiago.androidassistant.ui.designsystem.LumeButtonVariant
import com.tiago.androidassistant.ui.designsystem.LumeCard
import com.tiago.androidassistant.ui.designsystem.LumeDivider
import com.tiago.androidassistant.ui.designsystem.LumeExpandable
import com.tiago.androidassistant.ui.designsystem.LumeFeedbackLabels
import com.tiago.androidassistant.ui.designsystem.LumeIconTile
import com.tiago.androidassistant.ui.designsystem.LumeIcons
import com.tiago.androidassistant.ui.designsystem.LumeModelField
import com.tiago.androidassistant.ui.designsystem.LumeModelOptionRow
import com.tiago.androidassistant.ui.designsystem.LumeModelPickerSheet
import com.tiago.androidassistant.ui.designsystem.LumeNavGroup
import com.tiago.androidassistant.ui.designsystem.LumeNavRow
import com.tiago.androidassistant.ui.designsystem.LumeNote
import com.tiago.androidassistant.ui.designsystem.LumeNotice
import com.tiago.androidassistant.ui.designsystem.LumeOption
import com.tiago.androidassistant.ui.designsystem.LumeOptionList
import com.tiago.androidassistant.ui.designsystem.LumeSettingsSection
import com.tiago.androidassistant.ui.designsystem.LumeSkeletonRows
import com.tiago.androidassistant.ui.designsystem.LumeText
import com.tiago.androidassistant.ui.designsystem.LumeTextAction
import com.tiago.androidassistant.ui.designsystem.LumeTone

// ---------------------------------------------------------------------------------------------
// Hub
// ---------------------------------------------------------------------------------------------

/**
 * Hub (docs/design/configuracoes.md §3): Assistente (Conexão, Voz, Agente), Celular e app (Sistema e
 * permissões, Aparência) e Sobre. Cada linha tem resumo e selo; sem URL base, um aviso leva à
 * Conexão. [selected] marca a linha ativa em duas colunas.
 */
@Composable
fun SettingsHubContent(status: SettingsHubStatus, selected: SettingsPage?, onOpen: (SettingsPage) -> Unit) {
    if (status.connection == ConnectionStatus.EMPTY) {
        LumeNotice(
            title = stringResource(R.string.settings_hub_first_title),
            text = stringResource(R.string.settings_hub_first_body),
            tone = LumeTone.WARNING,
            actionLabel = stringResource(R.string.settings_hub_first_action),
            onAction = { onOpen(SettingsPage.CONNECTION) },
        )
    }
    val unsaved = LumeBadgeSpec(stringResource(R.string.settings_badge_unsaved), LumeTone.TERTIARY, dot = true)

    @Composable
    fun row(page: SettingsPage, icon: androidx.compose.ui.graphics.vector.ImageVector, tone: LumeTone, summary: String, badge: LumeBadgeSpec?) {
        val title = pageTitle(page)
        val shown = if (page in status.dirty) unsaved else badge
        LumeNavRow(
            icon = icon,
            tone = tone,
            title = title,
            summary = summary,
            badge = shown,
            selected = selected == page,
            description = if (shown != null) {
                stringResource(R.string.settings_nav_row_description_badge, title, shown.text, summary)
            } else {
                stringResource(R.string.settings_nav_row_description, title, summary)
            },
            onClick = { onOpen(page) },
        )
    }

    val connectionSummary = when (status.connection) {
        ConnectionStatus.EMPTY -> stringResource(R.string.settings_summary_connection_empty)
        ConnectionStatus.INVALID -> stringResource(R.string.settings_summary_connection_invalid)
        ConnectionStatus.OK -> stringResource(R.string.settings_summary_connection, status.host.orEmpty(), status.model)
    }
    val connectionBadge = when {
        status.connection != ConnectionStatus.OK -> LumeBadgeSpec(stringResource(R.string.settings_badge_configure), LumeTone.WARNING, dot = true)
        status.hasStoredKey -> LumeBadgeSpec(stringResource(R.string.settings_badge_key_saved), LumeTone.SUCCESS, dot = true)
        else -> null
    }
    val speech = if (status.voice.engine == TtsEngine.LITELLM) {
        val preset = VoicePresets.match(status.voice.voice, status.voice.instructions)
        val style = preset?.let { stringResource(presetName(it.id)) } ?: stringResource(R.string.settings_voice_custom_badge)
        stringResource(R.string.settings_summary_voice_litellm, style)
    } else {
        stringResource(R.string.settings_summary_engine_device)
    }
    val stt = stringResource(if (status.sttMode == SttMode.LITELLM) R.string.settings_summary_engine_litellm else R.string.settings_summary_engine_device)
    val agentSummary = if (!status.agent.enabled) {
        stringResource(R.string.settings_summary_agent_off)
    } else {
        stringResource(
            R.string.settings_summary_agent,
            stringResource(if (status.agent.webSearch) R.string.settings_summary_agent_web_on else R.string.settings_summary_agent_web_off),
            stringResource(if (status.agent.separateProfiles) R.string.settings_summary_agent_separate else R.string.settings_summary_agent_single),
        )
    }
    val listen = stringResource(listenSummary(status.listeningMode))
    val firstWarning = status.warnings.firstOrNull()?.let { stringResource(warningText(it)) }
    val systemSummary = if (firstWarning != null) {
        stringResource(R.string.settings_summary_system_with_warning, listen, firstWarning)
    } else {
        stringResource(R.string.settings_summary_system, listen)
    }
    val systemBadge = if (status.warnings.isEmpty()) {
        LumeBadgeSpec(stringResource(R.string.settings_badge_all_good), LumeTone.SUCCESS, dot = true)
    } else {
        LumeBadgeSpec(pluralStringResource(R.plurals.settings_badge_warnings, status.warnings.size, status.warnings.size), LumeTone.WARNING, dot = true)
    }
    val appearanceSummary = stringResource(
        R.string.settings_summary_appearance,
        themeName(status.appearance.themeId),
        stringResource(
            when (status.appearance.mode) {
                AppearanceMode.SYSTEM -> R.string.settings_summary_mode_system
                AppearanceMode.LIGHT -> R.string.settings_summary_mode_light
                AppearanceMode.DARK -> R.string.settings_summary_mode_dark
            },
        ),
    )

    LumeNavGroup(
        stringResource(R.string.settings_group_assistant),
        listOf(
            { row(SettingsPage.CONNECTION, LumeIcons.Link, LumeTone.PRIMARY, connectionSummary, connectionBadge) },
            { row(SettingsPage.VOICE, LumeIcons.Mic, LumeTone.SECONDARY, stringResource(R.string.settings_summary_voice, speech, stt), null) },
            { row(SettingsPage.AGENT, LumeIcons.Sparkle, LumeTone.PRIMARY, agentSummary, null) },
        ),
    )
    LumeNavGroup(
        stringResource(R.string.settings_group_device),
        listOf(
            { row(SettingsPage.SYSTEM, LumeIcons.Phone, LumeTone.TERTIARY, systemSummary, systemBadge) },
            { row(SettingsPage.APPEARANCE, LumeIcons.Contrast, LumeTone.SECONDARY, appearanceSummary, null) },
        ),
    )
    LumeNavGroup(
        stringResource(R.string.settings_group_about),
        listOf { row(SettingsPage.ABOUT, LumeIcons.Info, LumeTone.NEUTRAL, stringResource(R.string.settings_summary_about, BuildConfig.VERSION_NAME), null) },
    )
    LumeNote(stringResource(R.string.settings_hub_note))
}

private fun presetName(id: String): Int = when (id) {
    VoicePresets.SOFT.id -> R.string.settings_voice_preset_soft
    VoicePresets.BRIGHT.id -> R.string.settings_voice_preset_bright
    else -> R.string.settings_voice_preset_default
}

private fun listenSummary(mode: ListeningMode): Int = when (mode) {
    ListeningMode.OFF -> R.string.settings_summary_listen_off
    ListeningMode.APP_OPEN -> R.string.settings_summary_listen_app_open
    ListeningMode.ALWAYS -> R.string.settings_summary_listen_always
}

private fun warningText(warning: SystemWarning): Int = when (warning) {
    SystemWarning.BATTERY -> R.string.settings_summary_warning_battery
    SystemWarning.ROLE -> R.string.settings_summary_warning_role
    SystemWarning.FULL_SCREEN -> R.string.settings_summary_warning_fullscreen
}

// ---------------------------------------------------------------------------------------------
// Páginas
// ---------------------------------------------------------------------------------------------

/** Conteúdo de cada página, montado com as seções existentes (lógica de salvar/testar no ViewModel). */
@Composable
fun SettingsPageContent(
    page: SettingsPage,
    status: SettingsHubStatus,
    form: SettingsFormState,
    actions: SettingsPageActions,
    listening: Boolean,
    ignoringBattery: Boolean,
    compactHeight: Boolean,
) {
    val vm = actions.viewModel
    val connectionNote: @Composable () -> Unit = {
        LumeNotice(
            text = stringResource(R.string.settings_needs_connection_note),
            tone = LumeTone.NEUTRAL,
            icon = LumeIcons.Link,
            actionLabel = stringResource(R.string.settings_open_connection),
            onAction = { vm.open(SettingsPage.CONNECTION) },
        )
    }
    when (page) {
        SettingsPage.HUB -> Unit
        SettingsPage.CONNECTION -> ConnectionCard(
            form = ConnectionForm(
                baseUrl = form.baseUrl,
                apiKey = form.apiKeyInput,
                systemPrompt = form.systemPrompt,
                hasStoredKey = form.hasStoredKey,
                baseUrlError = form.baseUrlError,
                busy = form.isSaving || form.isTesting,
                baseUrlWarning = if (ConnectionWarnings.showCleartextWarning(form.baseUrl, vm.cleartextPolicy)) {
                    stringResource(R.string.settings_warning_cleartext_debug)
                } else {
                    null
                },
            ),
            onBaseUrl = {
                form.baseUrl = it
                form.baseUrlError = null
                vm.edited(SettingsPage.CONNECTION)
            },
            onApiKey = {
                form.apiKeyInput = it
                vm.edited(SettingsPage.CONNECTION)
            },
            onSystemPrompt = {
                form.systemPrompt = it
                vm.edited(SettingsPage.CONNECTION)
            },
            onRemoveKey = vm::removeStoredKey,
            modelField = {
                ModelFieldFor(
                    vm,
                    ModelField.CONNECTION,
                    stringResource(R.string.settings_model_label),
                    supporting = fieldErrorText(form.modelError) ?: stringResource(R.string.settings_model_supporting),
                )
            },
        )
        SettingsPage.VOICE -> {
            VoiceSettingsSection(
                form = VoiceForm(voice = form.voice, busy = form.isSavingVoice, previewing = form.previewJob != null),
                onChange = {
                    form.voice = it
                    vm.edited(SettingsPage.VOICE)
                },
                onPreview = { vm.previewVoice(actions.previewText) },
                modelField = { ModelFieldFor(vm, ModelField.TTS, stringResource(R.string.settings_voice_model_label)) },
                connectionNote = connectionNote,
            )
            LumeSettingsSection(stringResource(R.string.settings_voice_section_stt)) {
                TranscriptionCard(
                    form = TranscriptionForm(mode = form.sttMode, model = form.sttModel, busy = form.isSavingVoice || form.sttTesting, testing = form.sttTesting),
                    onMode = {
                        form.sttMode = it
                        vm.edited(SettingsPage.VOICE)
                    },
                    onTest = vm::testTranscription,
                    modelField = {
                        ModelFieldFor(
                            vm,
                            ModelField.STT,
                            stringResource(R.string.settings_stt_model_label),
                            supporting = stringResource(R.string.settings_stt_model_supporting, DEFAULT_REMOTE_STT_MODEL),
                        )
                    },
                )
            }
        }
        SettingsPage.AGENT -> AgentSettingsSection(
            form = form.agentForm,
            onChange = {
                form.agentForm = it
                vm.edited(SettingsPage.AGENT)
            },
            onOpenProfiles = { vm.open(SettingsPage.PROFILES) },
            lockedModelField = {
                ModelFieldFor(
                    vm,
                    ModelField.LOCKED,
                    stringResource(R.string.settings_agent_locked_model_label),
                    supporting = stringResource(R.string.settings_agent_locked_model_supporting),
                )
            },
            onOpenConnection = { vm.open(SettingsPage.CONNECTION) },
        )
        SettingsPage.PROFILES -> AgentProfilesSection(
            form = form.agentForm,
            onChange = {
                form.agentForm = it
                vm.edited(SettingsPage.AGENT)
            },
            onRemoveProfileKey = vm::removeAgentProfileKey,
            lockedModelField = { ModelFieldFor(vm, ModelField.PROFILE_LOCKED, stringResource(R.string.settings_agent_profile_model_label)) },
            unlockedModelField = { ModelFieldFor(vm, ModelField.PROFILE_UNLOCKED, stringResource(R.string.settings_agent_profile_model_label)) },
        )
        SettingsPage.SYSTEM -> SystemPage(status, actions, listening, ignoringBattery)
        SettingsPage.APPEARANCE -> AppearanceSection(status.appearance, actions.onAppearanceMode, actions.onTheme)
        SettingsPage.ABOUT -> AboutPage(actions.onOpenUrl)
    }
}

/** Sistema e permissões: Escuta no topo (issue #95), Assistente padrão e Alternativas do painel. */
@Composable
private fun SystemPage(status: SettingsHubStatus, actions: SettingsPageActions, listening: Boolean, ignoringBattery: Boolean) {
    val context = LocalContext.current
    LumeSettingsSection(stringResource(R.string.settings_section_listen)) {
        ListeningCard(
            mode = status.listeningMode,
            listening = listening,
            ignoringBattery = ignoringBattery,
            onMode = actions.onChooseListeningMode,
            onStopNow = actions.viewModel::stopListeningNow,
            onAllowBattery = { BatteryOptimization.requestExemption(context) },
            onOpenBatterySettings = {
                runCatching {
                    context.startActivity(BatteryOptimization.appSettingsIntent(context).addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK))
                }
            },
        )
    }
    LumeSettingsSection(stringResource(R.string.settings_section_assistant)) {
        AssistantRoleSection()
    }
    LumeSettingsSection(stringResource(R.string.settings_section_panel_fallback)) {
        PanelFallbackSection()
    }
    LumeNote(stringResource(R.string.settings_system_note), icon = LumeIcons.Phone)
}

/**
 * Cartão **Escuta** (issue #95, §5.3): modo em 3 opções que vale na hora, selo "Ouvindo agora" ou
 * "Parada", **Parar escuta agora** só enquanto ouve e a bateria (aviso, botões, passos da Samsung)
 * só no modo Sempre.
 */
@Composable
fun ListeningCard(
    mode: ListeningMode,
    listening: Boolean,
    ignoringBattery: Boolean,
    onMode: (ListeningMode) -> Unit,
    onStopNow: () -> Unit,
    onAllowBattery: () -> Unit,
    onOpenBatterySettings: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val modes = ListeningMode.entries
    LumeCard(modifier = modifier) {
        Column(verticalArrangement = Arrangement.spacedBy(AppTheme.spacing.md)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                LumeIconTile(LumeIcons.Headphones, LumeTone.SECONDARY)
                Spacer(Modifier.width(AppTheme.spacing.sm))
                Column(Modifier.weight(1f)) {
                    LumeText(stringResource(R.string.settings_listen_title), AppTheme.typography.titleMedium)
                    LumeText(stringResource(R.string.settings_listen_body), AppTheme.typography.bodySmall, color = AppTheme.colors.muted)
                }
                Spacer(Modifier.width(AppTheme.spacing.xs))
                LumeBadge(
                    stringResource(if (listening) R.string.settings_listen_now else R.string.settings_listen_stopped),
                    if (listening) LumeTone.SUCCESS else LumeTone.NEUTRAL,
                    dot = true,
                )
            }
            LumeOptionList(
                options = listOf(
                    LumeOption(stringResource(R.string.settings_listen_off), stringResource(R.string.settings_listen_off_desc)),
                    LumeOption(stringResource(R.string.settings_listen_app_open), stringResource(R.string.settings_listen_app_open_desc)),
                    LumeOption(stringResource(R.string.settings_listen_always), stringResource(R.string.settings_listen_always_desc)),
                ),
                selectedIndex = modes.indexOf(mode),
                onSelect = { if (modes[it] != mode) onMode(modes[it]) },
            )
            if (listening) {
                Column(verticalArrangement = Arrangement.spacedBy(AppTheme.spacing.xs)) {
                    LumeButton(stringResource(R.string.settings_listen_stop_now), onStopNow, variant = LumeButtonVariant.SOFT, icon = LumeIcons.Stop, compact = true)
                    LumeText(stringResource(R.string.settings_listen_stop_hint), AppTheme.typography.bodySmall, color = AppTheme.colors.muted)
                }
            }
            if (mode == ListeningMode.ALWAYS) {
                LumeDivider()
                LumeNotice(
                    title = stringResource(if (ignoringBattery) R.string.settings_battery_ok_title else R.string.settings_battery_restricted_title),
                    text = stringResource(if (ignoringBattery) R.string.settings_battery_ok else R.string.settings_battery_restricted),
                    tone = if (ignoringBattery) LumeTone.SUCCESS else LumeTone.WARNING,
                    icon = if (ignoringBattery) LumeIcons.Check else LumeIcons.Battery,
                )
                Column(verticalArrangement = Arrangement.spacedBy(AppTheme.spacing.cardGap)) {
                    if (!ignoringBattery) {
                        LumeButton(stringResource(R.string.settings_battery_button), onAllowBattery, variant = LumeButtonVariant.WARM, compact = true)
                    }
                    LumeButton(stringResource(R.string.settings_battery_open_app_settings), onOpenBatterySettings, variant = LumeButtonVariant.SOFT, compact = true)
                }
                LumeExpandable(stringResource(R.string.settings_samsung_title)) {
                    LumeText(stringResource(R.string.settings_samsung_steps), AppTheme.typography.bodySmall, color = AppTheme.colors.muted)
                }
            }
        }
    }
}

/** Sobre o Lume (Q2): versão, privacidade e licenças, com links para o site do projeto. */
@Composable
fun AboutPage(onOpenUrl: (String) -> Unit) {
    val privacyUrl = stringResource(R.string.settings_about_privacy_url)
    val licensesUrl = stringResource(R.string.settings_about_source_url)
    LumeCard {
        LumeText(stringResource(R.string.settings_about_version_title), AppTheme.typography.titleMedium)
        Spacer(Modifier.height(AppTheme.spacing.xxs))
        LumeText(stringResource(R.string.settings_about_version, BuildConfig.VERSION_NAME, BuildConfig.VERSION_CODE), AppTheme.typography.bodyMedium, color = AppTheme.colors.muted)
    }
    LumeCard {
        LumeText(stringResource(R.string.settings_about_privacy_title), AppTheme.typography.titleMedium)
        Spacer(Modifier.height(AppTheme.spacing.xxs))
        LumeText(stringResource(R.string.settings_about_privacy_body), AppTheme.typography.bodySmall, color = AppTheme.colors.muted)
        LumeTextAction(stringResource(R.string.settings_about_privacy_action), { onOpenUrl(privacyUrl) }, color = AppTheme.colors.primary)
    }
    LumeCard {
        LumeText(stringResource(R.string.settings_about_licenses_title), AppTheme.typography.titleMedium)
        Spacer(Modifier.height(AppTheme.spacing.xxs))
        LumeText(stringResource(R.string.settings_about_licenses_body), AppTheme.typography.bodySmall, color = AppTheme.colors.muted)
        LumeTextAction(stringResource(R.string.settings_about_source_action), { onOpenUrl(licensesUrl) }, color = AppTheme.colors.primary)
    }
}

// ---------------------------------------------------------------------------------------------
// Seletor de modelos (§5.2)
// ---------------------------------------------------------------------------------------------

@Composable
internal fun categoryLabel(category: ModelCategory): String = stringResource(
    when (category) {
        ModelCategory.CHAT -> R.string.settings_model_badge_chat
        ModelCategory.TTS -> R.string.settings_model_badge_tts
        ModelCategory.STT -> R.string.settings_model_badge_stt
        ModelCategory.OTHER -> R.string.settings_model_badge_other
    },
)

/** Valor exibido: no campo de transcrição, vazio é o padrão. */
@Composable
private fun displayModel(field: ModelField, value: String): String = when {
    field == ModelField.STT && value.isBlank() -> stringResource(R.string.settings_stt_default_option, DEFAULT_REMOTE_STT_MODEL)
    value.isBlank() -> stringResource(R.string.settings_model_none)
    else -> value
}

/** Campo de modelo ligado ao seletor: tipo do campo e, se a última lista não o tem, o aviso. */
@Composable
fun ModelFieldFor(vm: SettingsViewModel, field: ModelField, label: String, supporting: String? = null) {
    val value = vm.modelValue(field)
    val known = vm.fieldModels[field]
    val notFound = known != null && value.isNotBlank() && value !in known
    val type = categoryLabel(field.category)
    val badges = buildList {
        add(LumeBadgeSpec(type, LumeTone.SECONDARY))
        if (notFound) add(LumeBadgeSpec(stringResource(R.string.settings_model_badge_not_found), LumeTone.WARNING, dot = true))
    }
    val shown = displayModel(field, value)
    LumeModelField(
        label = label,
        value = shown,
        badges = badges,
        supporting = supporting,
        description = stringResource(R.string.settings_model_field_cd, label, shown, type),
        onClick = { vm.openPicker(field) },
    )
}

@Composable
private fun modelBadges(model: ServerModel): List<LumeBadgeSpec> = listOf(
    when (val category = model.category) {
        null -> LumeBadgeSpec(stringResource(R.string.settings_model_badge_untyped), LumeTone.NEUTRAL)
        else -> {
            val label = categoryLabel(category)
            LumeBadgeSpec(if (model.categoryGuessed) stringResource(R.string.settings_model_badge_guessed, label) else label, LumeTone.SECONDARY)
        }
    },
)

/** Folha do seletor: pré-filtrada pela categoria do campo, busca por nome e "Mostrar todos". */
@Composable
fun ModelPickerSheet(
    picker: ModelPickerState,
    vm: SettingsViewModel,
    feedbackLabels: LumeFeedbackLabels,
    onCopyDetails: (String) -> Unit,
) {
    val field = picker.field
    val current = vm.modelValue(field)
    val host = picker.host ?: "—"
    val fieldLabel = stringResource(
        when (field) {
            ModelField.CONNECTION -> R.string.settings_model_label
            ModelField.TTS -> R.string.settings_voice_model_label
            ModelField.STT -> R.string.settings_stt_model_label
            ModelField.LOCKED -> R.string.settings_agent_locked_model_label
            ModelField.PROFILE_LOCKED -> R.string.settings_agent_profile_locked
            ModelField.PROFILE_UNLOCKED -> R.string.settings_agent_profile_unlocked
        },
    )
    val result = picker.result
    val filter = if (picker.showAll) null else field.category
    val items = result?.let { filterModels(it.models, filter, picker.query) }.orEmpty()
    val serverIds = result?.models?.map { it.id }.orEmpty()
    LumeModelPickerSheet(
        title = stringResource(R.string.settings_picker_title),
        context = stringResource(R.string.settings_picker_context, fieldLabel, host),
        searchLabel = stringResource(R.string.settings_picker_search),
        searchPlaceholder = stringResource(R.string.settings_picker_search_hint),
        query = picker.query,
        onQuery = vm::pickerQuery,
        closeDescription = stringResource(R.string.settings_picker_close),
        onDismiss = vm::closePicker,
        footerAction = if (!picker.showAll && result != null && picker.error == null) stringResource(R.string.settings_picker_show_all) else null,
        onFooterAction = vm::pickerShowAll,
    ) {
        when {
            picker.needsConnection -> LumeNotice(
                text = stringResource(R.string.settings_picker_needs_connection),
                tone = LumeTone.WARNING,
                actionLabel = stringResource(R.string.settings_open_connection),
                onAction = {
                    vm.closePicker()
                    vm.open(SettingsPage.CONNECTION)
                },
            )
            picker.error != null && result == null -> {
                LumeActionFeedback(
                    feedback = picker.error,
                    labels = feedbackLabels,
                    onDismiss = vm::closePicker,
                    onCopyDetails = onCopyDetails,
                )
                LumeText(stringResource(R.string.settings_picker_current_keeps, displayModel(field, current)), AppTheme.typography.bodySmall, color = AppTheme.colors.muted)
                LumeButton(stringResource(R.string.settings_picker_retry), vm::retryPicker, variant = LumeButtonVariant.SOFT, compact = true)
            }
            picker.loading && result == null -> {
                LumeText(stringResource(R.string.settings_picker_loading, host), AppTheme.typography.bodySmall, color = AppTheme.colors.muted)
                LumeSkeletonRows(3)
            }
            result != null -> {
                if (picker.error != null) {
                    // Falhou a atualização, mas há lista em cache: mostra o erro e mantém a lista.
                    LumeActionFeedback(feedback = picker.error, labels = feedbackLabels, onDismiss = vm::retryPicker, onCopyDetails = onCopyDetails)
                }
                if (!result.typed) {
                    LumeText(stringResource(R.string.settings_picker_untyped_note), AppTheme.typography.bodySmall, color = AppTheme.colors.muted)
                }
                val query = picker.query.trim()
                // Valor atual no topo; fora da lista do servidor, com o selo de aviso (nunca é apagado).
                if (query.isEmpty() && (current.isNotBlank() || field == ModelField.STT)) {
                    val currentModel = result.models.firstOrNull { it.id == current }
                    val badges = buildList {
                        add(LumeBadgeSpec(stringResource(R.string.settings_model_badge_current), LumeTone.PRIMARY))
                        if (currentModel != null) addAll(modelBadges(currentModel))
                        else if (current.isNotBlank()) add(LumeBadgeSpec(stringResource(R.string.settings_model_badge_not_found), LumeTone.WARNING, dot = true))
                    }
                    LumeModelOptionRow(displayModel(field, current), selected = true, onClick = vm::closePicker, badges = badges)
                }
                if (field == ModelField.STT && query.isEmpty() && current.isNotBlank()) {
                    LumeModelOptionRow(
                        stringResource(R.string.settings_stt_default_option, DEFAULT_REMOTE_STT_MODEL),
                        selected = false,
                        onClick = { vm.chooseModel(field, "") },
                    )
                }
                val rest = items.filter { it.id != current }
                rest.forEach { model ->
                    LumeModelOptionRow(model.id, selected = false, onClick = { vm.chooseModel(field, model.id) }, badges = modelBadges(model))
                }
                if (rest.isEmpty()) {
                    val empty = when {
                        query.isNotEmpty() -> stringResource(R.string.settings_picker_no_match, query)
                        serverIds.isEmpty() -> stringResource(R.string.settings_picker_empty_all)
                        filter == ModelCategory.TTS -> stringResource(R.string.settings_picker_empty_tts)
                        filter == ModelCategory.STT -> stringResource(R.string.settings_picker_empty_stt)
                        else -> stringResource(R.string.settings_picker_empty_chat)
                    }
                    LumeText(empty, AppTheme.typography.bodyMedium, color = AppTheme.colors.muted)
                }
            }
        }
    }
}
