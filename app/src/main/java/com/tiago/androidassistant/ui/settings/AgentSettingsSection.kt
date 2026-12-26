package com.tiago.androidassistant.ui.settings

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import com.tiago.androidassistant.R
import com.tiago.androidassistant.agent.AgentMode
import com.tiago.androidassistant.data.AgentProfileSettings
import com.tiago.androidassistant.data.AgentSettings
import com.tiago.androidassistant.ui.designsystem.AppTheme
import com.tiago.androidassistant.ui.designsystem.LumeBadge
import com.tiago.androidassistant.ui.designsystem.LumeCard
import com.tiago.androidassistant.ui.designsystem.LumeNavGroup
import com.tiago.androidassistant.ui.designsystem.LumeNavRow
import com.tiago.androidassistant.ui.designsystem.LumeSettingsSection
import com.tiago.androidassistant.ui.designsystem.LumeIcons
import com.tiago.androidassistant.ui.designsystem.LumeNotice
import com.tiago.androidassistant.ui.designsystem.LumeSwitchRow
import com.tiago.androidassistant.ui.designsystem.LumeText
import com.tiago.androidassistant.ui.designsystem.LumeTextAction
import com.tiago.androidassistant.ui.designsystem.LumeTextField
import com.tiago.androidassistant.ui.designsystem.LumeTone

/** Campos editáveis de um perfil avançado; [apiKey] é a chave nova digitada (vazia = manter). */
data class AgentProfileForm(
    val model: String,
    val servers: String,
    val apiKey: String = "",
    val hasStoredKey: Boolean = false,
)

/** Estado de Configurações → Agente (sem estado próprio, para previews e prints). */
data class AgentForm(
    val enabled: Boolean = true,
    val lockedModel: String = AgentSettings.DEFAULT_LOCKED_MODEL,
    val servers: String = AgentSettings.formatServers(AgentSettings.DEFAULT_MCP_SERVERS),
    val webSearch: Boolean = true,
    val lockedReversibleWrites: Boolean = false,
    val separateProfiles: Boolean = false,
    val lockedProfile: AgentProfileForm = AgentProfileForm(
        AgentSettings.DEFAULT_LOCKED_MODEL,
        AgentSettings.formatServers(AgentSettings.DEFAULT_LOCKED_PROFILE_SERVERS),
    ),
    val unlockedProfile: AgentProfileForm = AgentProfileForm(
        AgentSettings.DEFAULT_UNLOCKED_MODEL,
        AgentSettings.formatServers(AgentSettings.DEFAULT_MCP_SERVERS),
    ),
    val busy: Boolean = false,
) {
    /** Configurações a salvar (as chaves novas vão à parte, cifradas pelo repositório). */
    fun toSettings(): AgentSettings = AgentSettings(
        enabled = enabled,
        lockedModel = lockedModel.trim().ifEmpty { AgentSettings.DEFAULT_LOCKED_MODEL },
        mcpServers = AgentSettings.parseServers(servers),
        webSearch = webSearch,
        lockedReversibleWrites = lockedReversibleWrites,
        separateProfiles = separateProfiles,
        lockedProfile = AgentProfileSettings(lockedProfile.model.trim(), mcpServers = AgentSettings.parseServers(lockedProfile.servers)),
        unlockedProfile = AgentProfileSettings(unlockedProfile.model.trim(), mcpServers = AgentSettings.parseServers(unlockedProfile.servers)),
    )

    companion object {
        fun from(settings: AgentSettings): AgentForm = AgentForm(
            enabled = settings.enabled,
            lockedModel = settings.lockedModel,
            servers = AgentSettings.formatServers(settings.mcpServers),
            webSearch = settings.webSearch,
            lockedReversibleWrites = settings.lockedReversibleWrites,
            separateProfiles = settings.separateProfiles,
            lockedProfile = settings.lockedProfile.toForm(),
            unlockedProfile = settings.unlockedProfile.toForm(),
        )

        private fun AgentProfileSettings.toForm() =
            AgentProfileForm(model = model, servers = AgentSettings.formatServers(mcpServers), hasStoredKey = hasApiKey)
    }
}

/**
 * Configurações › **Agente** (ADR 0024, docs/design/configuracoes.md §4), só com componentes do DS:
 * ferramentas (usar, busca web, ações com o celular bloqueado), modelos e servidores do modo simples
 * (modelo bloqueado pelo seletor [lockedModelField]; o desbloqueado é o da Conexão) e, em Avançado, a
 * linha para a subpágina **Perfis separados**. O Salvar é o do rodapé (vale para Agente e Perfis).
 */
@Composable
fun AgentSettingsSection(
    form: AgentForm,
    onChange: (AgentForm) -> Unit,
    onOpenProfiles: () -> Unit,
    modifier: Modifier = Modifier,
    lockedModelField: @Composable () -> Unit = {},
    onOpenConnection: () -> Unit = {},
) {
    Column(modifier, verticalArrangement = Arrangement.spacedBy(AppTheme.spacing.section)) {
        LumeSettingsSection(stringResource(R.string.settings_agent_section_tools)) {
            LumeCard {
                Column(verticalArrangement = Arrangement.spacedBy(AppTheme.spacing.md)) {
                    LumeText(stringResource(R.string.settings_agent_title), AppTheme.typography.titleMedium)
                    LumeSwitchRow(
                        title = stringResource(R.string.settings_agent_tools),
                        description = stringResource(R.string.settings_agent_tools_hint),
                        checked = form.enabled,
                        onCheckedChange = { if (!form.busy) onChange(form.copy(enabled = it)) },
                        icon = LumeIcons.Sparkle,
                        tone = LumeTone.PRIMARY,
                    )
                    if (form.enabled) {
                        LumeText(
                            stringResource(R.string.settings_agent_readonly_note),
                            AppTheme.typography.bodySmall,
                            color = AppTheme.colors.muted,
                        )
                        LumeSwitchRow(
                            title = stringResource(R.string.settings_agent_web_search),
                            description = stringResource(R.string.settings_agent_web_search_hint),
                            checked = form.webSearch,
                            onCheckedChange = { if (!form.busy) onChange(form.copy(webSearch = it)) },
                            icon = LumeIcons.Send,
                            tone = LumeTone.SECONDARY,
                        )
                        LumeSwitchRow(
                            title = stringResource(R.string.settings_agent_locked_writes),
                            description = stringResource(R.string.settings_agent_locked_writes_hint),
                            checked = form.lockedReversibleWrites,
                            onCheckedChange = { if (!form.busy) onChange(form.copy(lockedReversibleWrites = it)) },
                            icon = LumeIcons.Lock,
                            tone = LumeTone.SECONDARY,
                        )
                    }
                }
            }
        }
        if (form.enabled) {
            LumeSettingsSection(stringResource(R.string.settings_agent_section_models)) {
                if (form.separateProfiles) {
                    LumeNotice(
                        text = stringResource(R.string.settings_agent_profiles_on_notice),
                        tone = LumeTone.TERTIARY,
                        icon = LumeIcons.Lock,
                        actionLabel = stringResource(R.string.settings_agent_profiles_open),
                        onAction = onOpenProfiles,
                    )
                } else {
                    LumeCard {
                        Column(verticalArrangement = Arrangement.spacedBy(AppTheme.spacing.md)) {
                            Column {
                                lockedModelField()
                                LumeTextAction(stringResource(R.string.settings_open_connection), onOpenConnection, color = AppTheme.colors.primary)
                            }
                            LumeTextField(
                                value = form.servers,
                                onValueChange = { onChange(form.copy(servers = it)) },
                                label = stringResource(R.string.settings_agent_servers_label),
                                placeholder = stringResource(R.string.settings_agent_servers_hint),
                                supporting = stringResource(R.string.settings_agent_servers_supporting),
                            )
                        }
                    }
                }
            }
            LumeSettingsSection(stringResource(R.string.settings_section_advanced)) {
                val title = stringResource(R.string.settings_page_profiles)
                val summary = stringResource(if (form.separateProfiles) R.string.settings_summary_profiles_on else R.string.settings_summary_profiles_off)
                LumeNavGroup(
                    label = null,
                    rows = listOf {
                        LumeNavRow(
                            icon = LumeIcons.Lock,
                            tone = LumeTone.TERTIARY,
                            title = title,
                            summary = summary,
                            description = stringResource(R.string.settings_nav_row_description, title, summary),
                            onClick = onOpenProfiles,
                        )
                    },
                )
            }
        }
    }
}

/**
 * Subpágina **Perfis separados** (Agente › Avançado): o interruptor com o trade-off e, ligado, um
 * cartão por perfil (modelo pelo seletor, chave e servidores MCP). Salva junto com o Agente.
 */
@Composable
fun AgentProfilesSection(
    form: AgentForm,
    onChange: (AgentForm) -> Unit,
    onRemoveProfileKey: (AgentMode) -> Unit,
    modifier: Modifier = Modifier,
    lockedModelField: @Composable () -> Unit = {},
    unlockedModelField: @Composable () -> Unit = {},
) {
    Column(modifier, verticalArrangement = Arrangement.spacedBy(AppTheme.spacing.md)) {
        LumeCard {
            Column(verticalArrangement = Arrangement.spacedBy(AppTheme.spacing.md)) {
                LumeSwitchRow(
                    title = stringResource(R.string.settings_agent_profiles),
                    description = stringResource(R.string.settings_agent_profiles_hint),
                    checked = form.separateProfiles,
                    onCheckedChange = { if (!form.busy) onChange(form.copy(separateProfiles = it)) },
                    icon = LumeIcons.Lock,
                    tone = LumeTone.TERTIARY,
                )
                LumeText(
                    stringResource(R.string.settings_agent_tradeoff),
                    AppTheme.typography.bodySmall,
                    color = AppTheme.colors.muted,
                )
            }
        }
        if (form.separateProfiles) {
            AgentProfileCard(
                title = stringResource(R.string.settings_agent_profile_locked),
                profile = form.lockedProfile,
                busy = form.busy,
                onChange = { onChange(form.copy(lockedProfile = it)) },
                onRemoveKey = { onRemoveProfileKey(AgentMode.LOCKED) },
                modelField = lockedModelField,
            )
            AgentProfileCard(
                title = stringResource(R.string.settings_agent_profile_unlocked),
                profile = form.unlockedProfile,
                busy = form.busy,
                onChange = { onChange(form.copy(unlockedProfile = it)) },
                onRemoveKey = { onRemoveProfileKey(AgentMode.UNLOCKED) },
                modelField = unlockedModelField,
            )
        }
    }
}

@Composable
private fun AgentProfileCard(
    title: String,
    profile: AgentProfileForm,
    busy: Boolean,
    onChange: (AgentProfileForm) -> Unit,
    onRemoveKey: () -> Unit,
    modelField: @Composable () -> Unit,
) {
    LumeCard {
        Column(verticalArrangement = Arrangement.spacedBy(AppTheme.spacing.md)) {
            LumeText(title, AppTheme.typography.titleMedium)
            modelField()
            Column {
                LumeTextField(
                    value = profile.apiKey,
                    onValueChange = { onChange(profile.copy(apiKey = it)) },
                    label = stringResource(R.string.settings_agent_profile_key_label),
                    visualTransformation = PasswordVisualTransformation(),
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password, autoCorrectEnabled = false),
                    supporting = stringResource(
                        if (profile.hasStoredKey) R.string.settings_api_key_hint_saved else R.string.settings_agent_profile_key_hint_empty,
                    ),
                    trailingLabel = if (profile.hasStoredKey) {
                        { LumeBadge(stringResource(R.string.settings_api_key_saved_badge), LumeTone.SUCCESS) }
                    } else {
                        null
                    },
                )
                if (profile.hasStoredKey) {
                    LumeTextAction(
                        stringResource(R.string.settings_remove_key),
                        onRemoveKey,
                        color = AppTheme.colors.error,
                        enabled = !busy,
                    )
                }
            }
            LumeTextField(
                value = profile.servers,
                onValueChange = { onChange(profile.copy(servers = it)) },
                label = stringResource(R.string.settings_agent_servers_label),
                supporting = stringResource(R.string.settings_agent_servers_supporting),
            )
        }
    }
}
