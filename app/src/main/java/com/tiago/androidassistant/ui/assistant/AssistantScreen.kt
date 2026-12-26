package com.tiago.androidassistant.ui.assistant

import android.content.Intent
import android.net.Uri
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.isImeVisible
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.lifecycle.viewmodel.compose.viewModel
import com.tiago.androidassistant.R
import com.tiago.androidassistant.audio.AudioCapture
import com.tiago.androidassistant.core.AssistantState
import com.tiago.androidassistant.core.ConversationMessage
import com.tiago.androidassistant.core.MessageKind
import com.tiago.androidassistant.core.MessageRole
import com.tiago.androidassistant.core.MessageStatus
import com.tiago.androidassistant.service.AssistantService
import com.tiago.androidassistant.ui.designsystem.AppTheme
import com.tiago.androidassistant.ui.designsystem.LumeBackground
import com.tiago.androidassistant.ui.designsystem.LumeButton
import com.tiago.androidassistant.ui.designsystem.LumeButtonVariant
import com.tiago.androidassistant.ui.designsystem.LumeCard
import com.tiago.androidassistant.ui.designsystem.LumeComposer
import com.tiago.androidassistant.ui.designsystem.LumeComposerButton
import com.tiago.androidassistant.ui.designsystem.LumeIconButton
import com.tiago.androidassistant.ui.designsystem.LumeIcons
import com.tiago.androidassistant.ui.designsystem.LumeActionCard
import com.tiago.androidassistant.ui.designsystem.LumeActionItem
import com.tiago.androidassistant.ui.designsystem.LumeInterimBubble
import com.tiago.androidassistant.ui.designsystem.LumeMessageBubble
import com.tiago.androidassistant.ui.designsystem.LumeNotice
import com.tiago.androidassistant.ui.designsystem.LumeOrb
import com.tiago.androidassistant.ui.designsystem.LumeOrbPhase
import com.tiago.androidassistant.ui.designsystem.LumeProgressBar
import com.tiago.androidassistant.ui.designsystem.LumeRichText
import com.tiago.androidassistant.ui.designsystem.LumeStatusChip
import com.tiago.androidassistant.ui.designsystem.LumeSwitchRow
import com.tiago.androidassistant.ui.designsystem.LumeText
import com.tiago.androidassistant.ui.designsystem.LumeTextAction
import com.tiago.androidassistant.ui.designsystem.LumeTone
import com.tiago.androidassistant.ui.designsystem.LumeBadge
import com.tiago.androidassistant.ui.settings.BatteryOptimization
import com.tiago.androidassistant.ui.settings.rememberIgnoringBatteryOptimizations

/** Ações da tela principal (separadas do ViewModel para as previews). */
data class AssistantActions(
    val onOpenSettings: () -> Unit = {},
    val onStart: () -> Unit = {},
    val onStop: () -> Unit = {},
    val onCancel: () -> Unit = {},
    val onSend: (String) -> Unit = {},
    /** Microfone do composer: captura um comando falado agora (issue #94). */
    val onVoice: () -> Unit = {},
    val onClear: () -> Unit = {},
    val onAlwaysListening: (Boolean) -> Unit = {},
    val onAllowBattery: () -> Unit = {},
    val onOpenAppSettings: () -> Unit = {},
    val onDismissNotice: () -> Unit = {},
)

@Composable
fun AssistantScreen(
    onOpenSettings: () -> Unit,
    modifier: Modifier = Modifier,
    viewModel: AssistantViewModel = viewModel(factory = AssistantViewModel.Factory),
) {
    val context = LocalContext.current
    val ui by viewModel.uiState.collectAsState()
    val needsLocalNetwork by viewModel.needsLocalNetwork.collectAsState()

    // Pedido de permissão em curso foi para ligar o modo sempre ouvindo (não só a escuta) ou para o
    // microfone do composer (comando falado).
    var pendingAlways by rememberSaveable { mutableStateOf(false) }
    var pendingVoice by rememberSaveable { mutableStateOf(false) }
    val permissions = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions(),
    ) {
        // POST_NOTIFICATIONS e ACCESS_LOCAL_NETWORK são opcionais; o microfone não.
        when {
            !AudioCapture.hasRecordPermission(context) -> viewModel.onMicPermissionDenied()
            pendingAlways -> viewModel.setAlwaysListening(true)
            pendingVoice -> viewModel.startVoiceCommand()
            else -> viewModel.startListening()
        }
        pendingAlways = false
        pendingVoice = false
    }

    fun withPermissions(always: Boolean, voice: Boolean = false, action: () -> Unit) {
        val missing = AssistantService.missingPermissions(context, needsLocalNetwork)
        if (missing.isEmpty()) {
            action()
        } else {
            pendingAlways = always
            pendingVoice = voice
            permissions.launch(missing.toTypedArray())
        }
    }

    fun startListening() = withPermissions(always = false) { viewModel.startListening() }

    fun setAlwaysListening(enabled: Boolean) {
        if (enabled) withPermissions(always = true) { viewModel.setAlwaysListening(true) } else viewModel.setAlwaysListening(false)
    }

    val ignoringBattery = rememberIgnoringBatteryOptimizations()

    AssistantContent(
        ui = ui,
        ignoringBattery = ignoringBattery,
        modifier = modifier,
        actions = AssistantActions(
            onOpenSettings = onOpenSettings,
            onStart = ::startListening,
            onStop = viewModel::stopListening,
            onCancel = viewModel::cancelTurn,
            onSend = viewModel::sendText,
            onVoice = { withPermissions(always = false, voice = true) { viewModel.startVoiceCommand() } },
            onClear = viewModel::clearConversation,
            onAlwaysListening = ::setAlwaysListening,
            onAllowBattery = { BatteryOptimization.requestExemption(context) },
            onOpenAppSettings = {
                context.startActivity(
                    Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", context.packageName, null))
                        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
                )
                viewModel.dismissNotice()
            },
            onDismissNotice = viewModel::dismissNotice,
        ),
    )
}

/**
 * Tela principal sem estado: o mesmo conteúdo nas previews e no app (ADR 0032, issue #83).
 *
 * - Retrato: Lume (orbe e estado) em cima, avisos logo abaixo dele, depois a conversa; embaixo
 *   "Sempre ouvindo", o campo e os botões.
 * - Janela baixa (celular deitado, [AssistantLayout.sideBySide]): coluna do Lume (orbe/estado, avisos
 *   abaixo, "Sempre ouvindo", botões) ao lado da coluna do chat (conversa + campo juntos).
 * - Teclado aberto: avisos, "Sempre ouvindo" e botões saem só se a altura livre ficar abaixo de
 *   `AppTheme.sizes.typingRoomyHeight` ([AssistantLayout.hideSecondary]); tablet/janela alta mantém.
 *
 * [typing] é o teclado aberto (parâmetro para as previews simularem).
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun AssistantContent(
    ui: AssistantUiState,
    ignoringBattery: Boolean,
    actions: AssistantActions,
    modifier: Modifier = Modifier,
    typing: Boolean = WindowInsets.isImeVisible,
    /** Texto inicial do composer (só o catálogo de previews usa). */
    initialInput: String = "",
) {
    val spacing = AppTheme.spacing
    val sizes = AppTheme.sizes
    // Antes de qualquer ramo do layout: a chave posicional do rememberSaveable não muda ao girar
    // (retrato ↔ paisagem), então rascunho e posição da conversa são restaurados.
    var input by rememberSaveable { mutableStateOf(initialInput) }
    val listState = rememberLazyListState()
    AutoScrollToEnd(listState, ui.messages.size, ConversationScroll.progress(ui.messages.lastOrNull()))
    val phase = AssistantPresentation.phase(ui.status, ui.micPermissionDenied)
    val hasChat = ui.messages.isNotEmpty()

    val composer: @Composable () -> Unit = {
        // Um só botão (issue #94): enviar com texto; sem texto, voz, ouvindo (toque cancela) ou Parar.
        // Fala transcrita (wake word ou microfone) entra no campo e é enviada sozinha (issue #98): o
        // botão segue "ouvindo" (sem segundo envio) e o campo ignora edições até o envio.
        val drafting = ui.voiceDraft != null
        val button = AssistantPresentation.composerButton(ui.status, input.isNotBlank() && !drafting)
        LumeComposer(
            value = AssistantPresentation.composerText(input, ui.voiceDraft),
            onValueChange = { if (!drafting) input = it },
            placeholder = stringResource(AssistantPresentation.composerHint(ui.status)),
            button = button,
            buttonDescription = stringResource(AssistantPresentation.composerButtonDescription(button)),
            onButton = {
                when (button) {
                    LumeComposerButton.SEND -> {
                        actions.onSend(input)
                        input = ""
                    }
                    LumeComposerButton.VOICE -> actions.onVoice()
                    LumeComposerButton.LISTENING, LumeComposerButton.STOP -> actions.onCancel()
                }
            },
            buttonEnabled = button != LumeComposerButton.SEND || AssistantPresentation.canSend(ui.status),
        )
    }
    val alwaysListening: @Composable () -> Unit = {
        if (AssistantPresentation.showAlwaysListening(ui.status, ui.micPermissionDenied)) {
            LumeCard {
                LumeSwitchRow(
                    title = stringResource(R.string.assistant_always_title),
                    description = stringResource(if (ui.alwaysListening) R.string.assistant_always_on else R.string.assistant_always_off),
                    checked = ui.alwaysListening,
                    onCheckedChange = actions.onAlwaysListening,
                    icon = LumeIcons.Headphones,
                    tone = LumeTone.PRIMARY,
                )
            }
        }
    }

    LumeBackground(modifier) {
        // Altura da janela (sem o teclado): decide o lado a lado; abrir o teclado não troca o layout.
        BoxWithConstraints(
            modifier = Modifier
                .fillMaxSize()
                .systemBarsPadding(),
        ) {
            val sideBySide = AssistantLayout.sideBySide(maxHeight, sizes.compactHeight)
            // Altura livre (janela menos teclado): decide o que sai enquanto se digita.
            BoxWithConstraints(
                modifier = Modifier
                    .fillMaxSize()
                    .imePadding()
                    .padding(horizontal = spacing.screenH),
            ) {
                val showSecondary = !AssistantLayout.hideSecondary(typing, sideBySide, maxHeight, sizes.typingRoomyHeight)
                Column(Modifier.fillMaxSize()) {
                    TopBar(hasChat, actions)
                    if (sideBySide) {
                        Row(
                            horizontalArrangement = Arrangement.spacedBy(spacing.lg),
                            modifier = Modifier
                                .weight(1f)
                                .fillMaxWidth()
                                .padding(bottom = spacing.sm),
                        ) {
                            // Coluna do Lume: estado e avisos rolam; botões fixos embaixo.
                            Column(
                                verticalArrangement = Arrangement.spacedBy(spacing.cardGap),
                                modifier = Modifier
                                    .weight(1f)
                                    .fillMaxHeight(),
                            ) {
                                if (hasChat) {
                                    Column(
                                        verticalArrangement = Arrangement.spacedBy(spacing.cardGap),
                                        modifier = Modifier
                                            .weight(1f)
                                            .verticalScroll(rememberScrollState()),
                                    ) {
                                        CompactHeader(ui, phase)
                                        Notices(ui, ignoringBattery, actions)
                                        alwaysListening()
                                    }
                                } else {
                                    Hero(ui, phase, actions, Modifier.weight(1f)) {
                                        Notices(ui, ignoringBattery, actions)
                                        alwaysListening()
                                    }
                                }
                                MainActions(ui.status, actions)
                            }
                            // Coluna do chat: conversa e campo juntos.
                            Column(
                                verticalArrangement = Arrangement.spacedBy(spacing.cardGap),
                                modifier = Modifier
                                    .weight(1f)
                                    .fillMaxHeight(),
                            ) {
                                if (hasChat) {
                                    Conversation(ui.messages, listState, Modifier.weight(1f))
                                } else {
                                    Spacer(Modifier.weight(1f))
                                }
                                composer()
                            }
                        }
                    } else {
                        if (hasChat) {
                            CompactHeader(ui, phase)
                            if (showSecondary) {
                                Column(verticalArrangement = Arrangement.spacedBy(spacing.cardGap)) {
                                    Notices(ui, ignoringBattery, actions)
                                }
                            }
                            Conversation(ui.messages, listState, Modifier.weight(1f))
                        } else {
                            Hero(ui, phase, actions, Modifier.weight(1f)) {
                                if (showSecondary) Notices(ui, ignoringBattery, actions)
                            }
                        }
                        Column(verticalArrangement = Arrangement.spacedBy(spacing.cardGap), modifier = Modifier.padding(bottom = spacing.sm)) {
                            if (showSecondary) alwaysListening()
                            composer()
                            if (showSecondary) MainActions(ui.status, actions)
                        }
                    }
                }
            }
        }
    }
}

/** Topo limpo: só as ações úteis à direita (sem título "Assistente" nem bolinha). */
@Composable
private fun TopBar(hasChat: Boolean, actions: AssistantActions) {
    val spacing = AppTheme.spacing
    Row(
        horizontalArrangement = Arrangement.End,
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier
            .fillMaxWidth()
            .padding(top = spacing.xs),
    ) {
        if (hasChat) {
            LumeTextAction(stringResource(R.string.assistant_clear), actions.onClear)
            Spacer(Modifier.padding(start = spacing.xxs))
        }
        LumeIconButton(LumeIcons.Settings, stringResource(R.string.action_open_settings), actions.onOpenSettings)
    }
}

@Composable
private fun statusLabel(ui: AssistantUiState, copy: HeroCopy): String {
    val progress = (ui.status as? AssistantState.Preparing)?.progress
    return if (progress != null) stringResource(copy.chip, (progress * 100).toInt()) else stringResource(copy.chip)
}

/** Lume grande (sem conversa); [below] vem logo abaixo dele (avisos, issue #83). */
@Composable
private fun Hero(
    ui: AssistantUiState,
    phase: LumeOrbPhase,
    actions: AssistantActions,
    modifier: Modifier = Modifier,
    below: @Composable () -> Unit = {},
) {
    val spacing = AppTheme.spacing
    val copy = AssistantPresentation.hero(ui.status, ui.micPermissionDenied)
    val chip = statusLabel(ui, copy)
    val progress = (ui.status as? AssistantState.Preparing)?.progress
    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
        modifier = modifier
            .fillMaxWidth()
            .verticalScroll(rememberScrollState())
            .padding(vertical = spacing.md),
    ) {
        LumeOrb(
            phase = phase,
            size = AppTheme.sizes.orbHero,
            progress = progress,
            contentDescription = stringResource(R.string.assistant_orb_description, chip),
            ears = AssistantPresentation.ears(ui.status, ui.micPermissionDenied),
        )
        Spacer(Modifier.padding(top = spacing.md))
        // Selo + título + subtítulo como uma região anunciada (P2-10: liveRegion educado).
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            modifier = Modifier.semantics(mergeDescendants = true) { liveRegion = LiveRegionMode.Polite },
        ) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(spacing.xs)) {
                LumeStatusChip(chip, waves = copy.waves, wavesMoving = copy.wavesMoving)
                // Wake word "oi, Lume" v3 experimental (ADR 0027, issue #90): selo junto do estado de espera.
                if (copy.experimentalWake) LumeBadge(stringResource(R.string.assistant_wake_experimental), LumeTone.WARNING)
            }
            Spacer(Modifier.padding(top = spacing.sm))
            LumeText(
                stringResource(copy.title),
                AppTheme.typography.headlineLarge,
                textAlign = TextAlign.Center,
                modifier = Modifier.padding(horizontal = spacing.md),
            )
            copy.body?.let {
                Spacer(Modifier.padding(top = spacing.titleGap))
                LumeRichText(
                    stringResource(it),
                    AppTheme.typography.bodyMedium,
                    textAlign = TextAlign.Center,
                    modifier = Modifier.padding(horizontal = spacing.lg),
                )
            }
        }
        if (progress != null) {
            Spacer(Modifier.padding(top = spacing.md))
            Column(Modifier.padding(horizontal = spacing.xxl)) {
                Row(Modifier.fillMaxWidth()) {
                    Spacer(Modifier.weight(1f))
                    LumeText(stringResource(R.string.assistant_download_progress, (progress * 100).toInt()), AppTheme.typography.labelMedium, color = AppTheme.colors.muted)
                }
                Spacer(Modifier.padding(top = spacing.xxs))
                LumeProgressBar(progress)
            }
        }
        Column(
            verticalArrangement = Arrangement.spacedBy(spacing.cardGap),
            modifier = Modifier
                .fillMaxWidth()
                .padding(top = spacing.lg),
        ) {
            val status = ui.status
            if (status is AssistantState.Error && !ui.micPermissionDenied) {
                val error = AssistantPresentation.sessionError(status.message)
                LumeNotice(
                    title = stringResource(error.title),
                    text = stringResource(error.body) + "\n" + stringResource(R.string.assistant_error_detail, status.message),
                    tone = LumeTone.ERROR,
                )
            }
            if (ui.micPermissionDenied) {
                LumeNotice(
                    text = stringResource(R.string.assistant_denied_notice),
                    tone = LumeTone.ERROR,
                    icon = LumeIcons.MicOff,
                    actionLabel = stringResource(R.string.assistant_open_app_settings),
                    onAction = actions.onOpenAppSettings,
                )
            }
            below()
        }
    }
}

/**
 * Lume pequeno com conversa. Ouvindo à espera da wake word, o selo "Ouvindo 'oi, Lume'" sai
 * (issue #83): o orbe leva a descrição do estado na região viva.
 */
@Composable
private fun CompactHeader(ui: AssistantUiState, phase: LumeOrbPhase) {
    val copy = AssistantPresentation.hero(ui.status, ui.micPermissionDenied)
    val chip = statusLabel(ui, copy)
    val showChip = AssistantPresentation.showHeaderChip(ui.status, ui.micPermissionDenied)
    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = AppTheme.spacing.xs)
            .semantics(mergeDescendants = true) { liveRegion = LiveRegionMode.Polite },
    ) {
        LumeOrb(
            phase,
            AppTheme.sizes.orbHeader,
            ringed = false,
            progress = (ui.status as? AssistantState.Preparing)?.progress,
            contentDescription = if (showChip) null else stringResource(R.string.assistant_orb_description, chip),
            ears = AssistantPresentation.ears(ui.status, ui.micPermissionDenied),
        )
        if (showChip) {
            Spacer(Modifier.padding(top = AppTheme.spacing.xs))
            LumeStatusChip(chip, waves = copy.waves, wavesMoving = copy.wavesMoving)
        }
        if (phase == LumeOrbPhase.SPEAK) {
            copy.body?.let {
                Spacer(Modifier.padding(top = AppTheme.spacing.xs))
                LumeText(stringResource(it), AppTheme.typography.bodyMedium, color = AppTheme.colors.muted, textAlign = TextAlign.Center)
            }
        }
    }
}

@Composable
private fun Notices(ui: AssistantUiState, ignoringBattery: Boolean, actions: AssistantActions) {
    if (ui.alwaysListening && !ignoringBattery && !ui.status.let { it is AssistantState.Error }) {
        LumeNotice(
            text = stringResource(R.string.assistant_battery_warning),
            tone = LumeTone.WARNING,
            icon = LumeIcons.Battery,
            actionLabel = stringResource(R.string.assistant_battery_allow),
            onAction = actions.onAllowBattery,
        )
    }
    if (ui.configured == false) {
        LumeNotice(
            text = stringResource(R.string.assistant_error_not_configured),
            tone = LumeTone.WARNING,
            actionLabel = stringResource(R.string.assistant_open_settings),
            onAction = actions.onOpenSettings,
        )
    }
    val notice = ui.notice
    if (notice != null && !ui.micPermissionDenied) {
        LumeNotice(
            text = notice,
            tone = LumeTone.ERROR,
            actionLabel = stringResource(R.string.assistant_dismiss),
            onAction = actions.onDismissNotice,
        )
    }
}

@Composable
private fun MainActions(status: AssistantState, actions: AssistantActions) {
    Row(horizontalArrangement = Arrangement.spacedBy(AppTheme.spacing.sm), modifier = Modifier.fillMaxWidth()) {
        for (action in AssistantPresentation.actions(status)) {
            when (action) {
                MainAction.START -> LumeButton(
                    stringResource(R.string.assistant_start_listening),
                    actions.onStart,
                    icon = LumeIcons.Mic,
                    modifier = Modifier.weight(1f),
                )
                MainAction.RETRY -> LumeButton(stringResource(R.string.assistant_retry), actions.onStart, modifier = Modifier.weight(1f))
                // Ação do turno só no composer (issue #94); a base não repete Parar/Cancelar.
                MainAction.CANCEL, MainAction.STOP_REPLY -> Unit
                MainAction.STOP -> LumeButton(
                    stringResource(R.string.assistant_stop_listening),
                    actions.onStop,
                    variant = LumeButtonVariant.SOFT,
                    icon = LumeIcons.Stop,
                    modifier = Modifier.weight(1f),
                )
            }
        }
    }
}

@Composable
private fun Conversation(messages: List<ConversationMessage>, listState: LazyListState, modifier: Modifier = Modifier) {
    LazyColumn(
        state = listState,
        modifier = modifier.fillMaxWidth(),
        contentPadding = PaddingValues(vertical = AppTheme.spacing.md),
        verticalArrangement = Arrangement.spacedBy(AppTheme.spacing.md),
    ) {
        items(messages, key = { it.id }) { ConversationItem(it) }
    }
}

/**
 * Um item da conversa (issue #80): pedido do usuário e resposta final em bolhas, fala
 * intermediária em caixa própria e as ações do modo agêntico em cartão.
 */
@Composable
internal fun ConversationItem(message: ConversationMessage) {
    when (message.kind) {
        MessageKind.INTERIM -> LumeInterimBubble(stringResource(R.string.assistant_role_interim), message.text)
        MessageKind.ACTIONS -> LumeActionCard(
            title = stringResource(ConversationPresentation.actionsTitle(message.actions.size)),
            items = message.actions.map { action ->
                LumeActionItem(action.label, stringResource(ConversationPresentation.statusText(action.state)), ConversationPresentation.look(action.state))
            },
        )
        MessageKind.USER, MessageKind.REPLY -> MessageBubble(message)
    }
}

@Composable
private fun MessageBubble(message: ConversationMessage) {
    val isUser = message.role == MessageRole.USER
    LumeMessageBubble(
        roleLabel = stringResource(if (isUser) R.string.assistant_role_user else R.string.assistant_role_assistant),
        text = message.text,
        isUser = isUser,
        streaming = message.status == MessageStatus.STREAMING,
        statusText = when (message.status) {
            MessageStatus.STREAMING -> R.string.assistant_message_streaming
            MessageStatus.INTERRUPTED -> R.string.assistant_message_interrupted
            MessageStatus.FAILED -> R.string.assistant_message_failed
            else -> null
        }?.let { stringResource(it) },
    )
}
