package com.tiago.androidassistant.ui.designsystem

import android.view.accessibility.AccessibilityManager
import androidx.activity.compose.BackHandler
import androidx.compose.animation.animateContentSize
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.window.Dialog
import kotlinx.coroutines.delay

/*
 * Configurações em hub + páginas (docs/design/configuracoes.md §9): linha do hub, grupo, rodapé
 * fixo com a área de resultado, campo e seletor de modelos, lista e detalhe em tela larga e o
 * diálogo de confirmação. Só tokens do Lume.
 */

/** Selo de uma linha ou campo: texto + tom (o tom nunca é a única pista). */
data class LumeBadgeSpec(val text: String, val tone: LumeTone, val dot: Boolean = false)

/**
 * Linha do hub: ícone tonal, título, resumo do estado atual (até 2 linhas), selo opcional abaixo do
 * resumo (quebra bem com fonte grande) e chevron. A linha inteira é tocável (≥ 48 dp) e o TalkBack lê
 * uma descrição única ([description]).
 */
@Composable
fun LumeNavRow(
    icon: ImageVector,
    tone: LumeTone,
    title: String,
    summary: String,
    description: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    badge: LumeBadgeSpec? = null,
    selected: Boolean = false,
) {
    val colors = AppTheme.colors
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = modifier
            .fillMaxWidth()
            .heightIn(min = AppTheme.sizes.touchTarget)
            .background(if (selected) colors.primaryContainer else colors.transparent)
            .clickable(role = Role.Button, onClick = onClick)
            .clearAndSetSemantics {
                contentDescription = description
                role = Role.Button
                if (selected) stateDescription = description
                onClick { onClick(); true }
            }
            .padding(horizontal = AppTheme.spacing.md, vertical = AppTheme.spacing.sm),
    ) {
        LumeIconTile(icon, tone)
        Spacer(Modifier.width(AppTheme.spacing.sm))
        Column(Modifier.weight(1f)) {
            Text(title, style = AppTheme.typography.titleMedium, color = if (selected) colors.onPrimaryContainer else colors.onBackground)
            Spacer(Modifier.height(AppTheme.spacing.hairline))
            Text(summary, style = AppTheme.typography.bodySmall, color = colors.muted, maxLines = 2)
            if (badge != null) {
                Spacer(Modifier.height(AppTheme.spacing.xxs))
                LumeBadge(badge.text, badge.tone, dot = badge.dot)
            }
        }
        Spacer(Modifier.width(AppTheme.spacing.xs))
        Icon(LumeIcons.ChevronRight, contentDescription = null, tint = colors.muted, modifier = Modifier.size(AppTheme.sizes.icon))
    }
}

/** Grupo do hub: rótulo em caixa alta + cartão sem padding com as linhas separadas por divisória. */
@Composable
fun LumeNavGroup(label: String?, rows: List<@Composable () -> Unit>, modifier: Modifier = Modifier) {
    val card: @Composable () -> Unit = {
        LumeCard(contentPadding = PaddingValues(AppTheme.spacing.none)) {
            Column(Modifier.clip(AppTheme.shapes.cardLarge)) {
                rows.forEachIndexed { index, row ->
                    if (index > 0) LumeDivider()
                    row()
                }
            }
        }
    }
    if (label == null) Box(modifier) { card() } else LumeSettingsSection(label, modifier) { card() }
}

/** Tom e conteúdo de uma mensagem da área de resultado (§5.1). */
enum class LumeFeedbackKind { SUCCESS, ERROR, WARNING, PROGRESS }

/**
 * Mensagem da área de resultado. [details] é texto *rótulo: valor* por linha, nunca com segredo.
 * [id] muda a cada ação nova (zera o "Detalhes" aberto). [actionLabel] é uma ação curta (ex.:
 * "Abrir ajustes").
 */
data class LumeFeedback(
    val kind: LumeFeedbackKind,
    val summary: String,
    val details: String? = null,
    val actionLabel: String? = null,
    val id: Long = 0,
    /** Detalhes já abertos (previews/prints); o usuário abre e fecha à vontade. */
    val expanded: Boolean = false,
)

/** Textos acessíveis da área de resultado (vêm das strings da tela). */
data class LumeFeedbackLabels(
    val details: String,
    val detailsErrorDescription: String,
    val detailsResultDescription: String,
    val collapsed: String,
    val expanded: String,
    val close: String,
    val copy: String,
)

/**
 * Área de resultado de salvar/testar (§5.1): tom do [LumeNotice], resumo curto em `titleSmall`,
 * **Detalhes** recolhível (caixa `surface` com borda, rola por dentro acima de
 * `feedbackDetailsMaxHeight`), **Copiar detalhes** e **Fechar**. Sucesso some sozinho depois de
 * `feedbackAutoDismissMs`, menos com os detalhes abertos ou com o TalkBack ligado.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun LumeActionFeedback(
    feedback: LumeFeedback,
    labels: LumeFeedbackLabels,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
    onAction: (() -> Unit)? = null,
    onCopyDetails: ((String) -> Unit)? = null,
    onSummaryClick: (() -> Unit)? = null,
    floating: Boolean = false,
) {
    val tone = when (feedback.kind) {
        LumeFeedbackKind.SUCCESS -> LumeTone.SUCCESS
        LumeFeedbackKind.ERROR -> LumeTone.ERROR
        LumeFeedbackKind.WARNING -> LumeTone.WARNING
        LumeFeedbackKind.PROGRESS -> LumeTone.NEUTRAL
    }
    val fg = if (feedback.kind == LumeFeedbackKind.PROGRESS) AppTheme.colors.onBackground else tone.onContainer()
    var expanded by rememberSaveable(feedback.id) { mutableStateOf(feedback.expanded) }
    val context = LocalContext.current
    val touchExploration = remember(context) {
        context.getSystemService(AccessibilityManager::class.java)?.isTouchExplorationEnabled == true
    }
    val dismissMs = AppTheme.motion.feedbackAutoDismissMs.toLong()
    LaunchedEffect(feedback.id, expanded, touchExploration) {
        if (feedback.kind == LumeFeedbackKind.SUCCESS && !expanded && !touchExploration) {
            delay(dismissMs)
            onDismiss()
        }
    }
    val shape = AppTheme.shapes.notice
    Surface(
        shape = shape,
        color = tone.container(),
        contentColor = fg,
        border = BorderStroke(AppTheme.sizes.borderThin, tone.accent().copy(alpha = 0.22f)),
        modifier = modifier
            .fillMaxWidth()
            .then(if (floating) Modifier.shadow(AppTheme.spacing.xs, shape, ambientColor = AppTheme.colors.scrim, spotColor = AppTheme.colors.scrim) else Modifier)
            .animateContentSize(AppTheme.animations.content()),
    ) {
        Column(Modifier.padding(start = AppTheme.spacing.md, top = AppTheme.spacing.xxs, bottom = AppTheme.spacing.xs)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                val icon = when (feedback.kind) {
                    LumeFeedbackKind.SUCCESS -> LumeIcons.Check
                    LumeFeedbackKind.ERROR, LumeFeedbackKind.WARNING -> LumeIcons.Warning
                    LumeFeedbackKind.PROGRESS -> LumeIcons.Sparkle
                }
                Icon(icon, contentDescription = null, modifier = Modifier.size(AppTheme.sizes.iconSmall))
                Spacer(Modifier.width(AppTheme.spacing.sm))
                Text(
                    feedback.summary,
                    style = AppTheme.typography.titleSmall,
                    color = fg,
                    modifier = Modifier
                        .weight(1f)
                        .padding(vertical = AppTheme.spacing.xs)
                        .then(if (onSummaryClick != null) Modifier.clickable(role = Role.Button, onClick = onSummaryClick) else Modifier)
                        .semantics {
                            liveRegion = if (feedback.kind == LumeFeedbackKind.ERROR) LiveRegionMode.Assertive else LiveRegionMode.Polite
                        },
                )
                if (feedback.kind != LumeFeedbackKind.PROGRESS) {
                    LumeIconButton(
                        LumeIcons.Close,
                        labels.close,
                        onDismiss,
                        container = AppTheme.colors.transparent,
                        content = fg,
                        elevated = false,
                    )
                } else {
                    Spacer(Modifier.width(AppTheme.spacing.md))
                }
            }
            val hasDetails = feedback.details != null
            if (hasDetails || (feedback.actionLabel != null && onAction != null)) {
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(AppTheme.spacing.xs),
                    verticalArrangement = Arrangement.Center,
                    modifier = Modifier.padding(start = AppTheme.spacing.lg, end = AppTheme.spacing.md),
                ) {
                    if (feedback.actionLabel != null && onAction != null) {
                        LumeTextAction(feedback.actionLabel, onAction, color = fg, underline = true)
                    }
                    if (hasDetails) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier
                                .heightIn(min = AppTheme.sizes.touchTarget)
                                .clip(AppTheme.shapes.pill)
                                .toggleable(value = expanded, role = Role.Button, onValueChange = { expanded = it })
                                .semantics {
                                    contentDescription = if (feedback.kind == LumeFeedbackKind.ERROR) labels.detailsErrorDescription else labels.detailsResultDescription
                                    stateDescription = if (expanded) labels.expanded else labels.collapsed
                                }
                                .padding(horizontal = AppTheme.spacing.xs),
                        ) {
                            Text(labels.details, style = AppTheme.typography.labelLarge, color = fg)
                            Spacer(Modifier.width(AppTheme.spacing.xxs))
                            Icon(
                                LumeIcons.ExpandMore,
                                contentDescription = null,
                                tint = fg,
                                modifier = Modifier.size(AppTheme.sizes.iconSmall).rotate(if (expanded) 180f else 0f),
                            )
                        }
                    }
                }
            }
            if (expanded && feedback.details != null) {
                Box(
                    Modifier
                        .padding(end = AppTheme.spacing.md, top = AppTheme.spacing.xxs)
                        .fillMaxWidth()
                        .heightIn(max = AppTheme.sizes.feedbackDetailsMaxHeight)
                        .background(AppTheme.colors.surface, AppTheme.shapes.sm)
                        .border(AppTheme.sizes.borderThin, AppTheme.colors.outline, AppTheme.shapes.sm),
                ) {
                    Column(
                        Modifier
                            .verticalScroll(rememberScrollState())
                            .padding(AppTheme.spacing.sm),
                    ) {
                        Text(feedback.details, style = AppTheme.typography.bodySmall, color = AppTheme.colors.onBackground)
                        if (onCopyDetails != null) {
                            LumeTextAction(labels.copy, { onCopyDetails(feedback.details) }, color = AppTheme.colors.primary)
                        }
                    }
                }
            }
        }
    }
}

/**
 * Rodapé fixo da página (§5): área de resultado em cima, dica "Alterações não salvas" com ponto
 * `tertiary` e a linha de botões (Salvar + ação de teste). Fica em `surfaceRaised` com borda.
 */
@Composable
fun LumeSaveBar(
    modifier: Modifier = Modifier,
    unsavedHint: String? = null,
    feedback: @Composable (() -> Unit)? = null,
    actions: @Composable RowScope.() -> Unit,
) {
    val colors = AppTheme.colors
    Surface(
        color = colors.surfaceRaised,
        contentColor = colors.onBackground,
        border = BorderStroke(AppTheme.sizes.borderThin, colors.outline),
        shape = AppTheme.shapes.sheet,
        modifier = modifier.fillMaxWidth(),
    ) {
        Column(
            verticalArrangement = Arrangement.spacedBy(AppTheme.spacing.xs),
            modifier = Modifier.padding(horizontal = AppTheme.spacing.settingsH, vertical = AppTheme.spacing.sm),
        ) {
            feedback?.invoke()
            if (unsavedHint != null) {
                Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(start = AppTheme.spacing.xxs)) {
                    Box(Modifier.size(AppTheme.sizes.chipDot).background(colors.tertiary, AppTheme.shapes.circle))
                    Spacer(Modifier.width(AppTheme.spacing.xs))
                    Text(unsavedHint, style = AppTheme.typography.bodySmall, color = colors.muted)
                }
            }
            LumeActionRow(content = actions)
        }
    }
}

/**
 * Estrutura de uma página de Configurações sem o fundo (o fundo é do contêiner, para a lista e o
 * detalhe dividirem o mesmo): barra do título (voltar opcional, título, [trailing]), conteúdo
 * rolável e [bottomBar] fixo.
 */
@Composable
fun LumeSettingsPane(
    title: String,
    backDescription: String,
    modifier: Modifier = Modifier,
    onBack: (() -> Unit)? = null,
    kicker: String? = null,
    scrollState: ScrollState = rememberScrollState(),
    trailing: @Composable (RowScope.() -> Unit)? = null,
    bottomBar: @Composable (() -> Unit)? = null,
    overlay: @Composable (androidx.compose.foundation.layout.BoxScope.() -> Unit)? = null,
    content: @Composable ColumnScope.() -> Unit,
) {
    Column(modifier.fillMaxSize()) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = AppTheme.sizes.touchTarget + AppTheme.spacing.xs)
                .padding(
                    start = if (onBack != null) AppTheme.spacing.xxs else AppTheme.spacing.settingsH,
                    end = AppTheme.spacing.settingsH,
                    top = AppTheme.spacing.xs,
                ),
        ) {
            if (onBack != null) {
                LumeIconButton(LumeIcons.ArrowBack, backDescription, onBack, container = AppTheme.colors.transparent, elevated = false)
                Spacer(Modifier.width(AppTheme.spacing.xs))
            }
            Column(Modifier.weight(1f)) {
                if (kicker != null) Text(kicker.uppercase(), style = AppTheme.typography.overline, color = AppTheme.colors.muted)
                Text(
                    title,
                    style = AppTheme.typography.headlineMedium,
                    color = AppTheme.colors.onBackground,
                    modifier = Modifier.semantics { heading() },
                )
            }
            trailing?.invoke(this)
        }
        Box(Modifier.weight(1f).fillMaxWidth()) {
            Column(
                verticalArrangement = Arrangement.spacedBy(AppTheme.spacing.section),
                modifier = Modifier
                    .fillMaxSize()
                    .verticalScroll(scrollState)
                    .padding(horizontal = AppTheme.spacing.settingsH, vertical = AppTheme.spacing.md),
                content = content,
            )
            overlay?.invoke(this)
        }
        bottomBar?.invoke()
    }
}

/**
 * Lista e detalhe lado a lado (janela com largura ≥ `settingsWideWidth`, docs/design/configuracoes.md
 * §7): lista com `settingsListPane` à esquerda, divisória e o detalhe com até `panelSheetMaxWidth`.
 */
@Composable
fun LumeSettingsListDetail(
    list: @Composable () -> Unit,
    detail: @Composable () -> Unit,
    modifier: Modifier = Modifier,
) {
    val sizes = AppTheme.sizes
    Row(modifier.fillMaxSize()) {
        Box(Modifier.width(sizes.settingsListPane).fillMaxHeight()) { list() }
        Box(Modifier.width(sizes.divider).fillMaxHeight().background(AppTheme.colors.outline))
        Box(Modifier.weight(1f).fillMaxHeight(), contentAlignment = Alignment.TopCenter) {
            Box(Modifier.widthIn(max = sizes.panelSheetMaxWidth).fillMaxHeight()) { detail() }
        }
    }
}

/**
 * Campo de modelo (§5.2): parece um [LumeTextField], mas é só leitura e abre o seletor. Mostra o
 * valor, os selos (tipo, "não encontrado no servidor") e o chevron.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun LumeModelField(
    label: String,
    value: String,
    description: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    badges: List<LumeBadgeSpec> = emptyList(),
    supporting: String? = null,
    enabled: Boolean = true,
) {
    val colors = AppTheme.colors
    Column(modifier.fillMaxWidth()) {
        Text(label, style = AppTheme.typography.labelMedium, color = colors.muted)
        Spacer(Modifier.height(AppTheme.spacing.xs - AppTheme.spacing.hairline))
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = AppTheme.sizes.buttonCompactHeight)
                .clip(AppTheme.shapes.md)
                .background(colors.surface, AppTheme.shapes.md)
                .border(AppTheme.sizes.borderThin, colors.outlineStrong, AppTheme.shapes.md)
                .clickable(enabled = enabled, role = Role.Button, onClick = onClick)
                .clearAndSetSemantics {
                    contentDescription = description
                    role = Role.Button
                    if (enabled) onClick { onClick(); true }
                }
                .padding(horizontal = AppTheme.spacing.md - AppTheme.spacing.hairline, vertical = AppTheme.spacing.xs),
        ) {
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(AppTheme.spacing.xs),
                verticalArrangement = Arrangement.spacedBy(AppTheme.spacing.xxs),
                modifier = Modifier.weight(1f),
            ) {
                Text(value, style = AppTheme.typography.bodyLarge, color = colors.onBackground, modifier = Modifier.align(Alignment.CenterVertically))
                badges.forEach { LumeBadge(it.text, it.tone, Modifier.align(Alignment.CenterVertically), dot = it.dot) }
            }
            Spacer(Modifier.width(AppTheme.spacing.xs))
            Icon(LumeIcons.ExpandMore, contentDescription = null, tint = colors.muted, modifier = Modifier.size(AppTheme.sizes.icon))
        }
        if (supporting != null) {
            Spacer(Modifier.height(AppTheme.spacing.xxs))
            Text(supporting, style = AppTheme.typography.bodySmall, color = colors.muted)
        }
    }
}

/** Linha do seletor de modelos: id, selos e "atual" com check; a linha inteira escolhe. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun LumeModelOptionRow(
    id: String,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    badges: List<LumeBadgeSpec> = emptyList(),
) {
    val colors = AppTheme.colors
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = modifier
            .fillMaxWidth()
            .heightIn(min = AppTheme.sizes.touchTarget)
            .clip(AppTheme.shapes.md)
            .border(
                if (selected) AppTheme.sizes.borderSelected else AppTheme.sizes.borderThin,
                if (selected) colors.primary else colors.outline,
                AppTheme.shapes.md,
            )
            .selectable(selected = selected, role = Role.RadioButton, onClick = onClick)
            .padding(horizontal = AppTheme.spacing.md, vertical = AppTheme.spacing.xs),
    ) {
        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(AppTheme.spacing.xs),
            verticalArrangement = Arrangement.spacedBy(AppTheme.spacing.xxs),
            modifier = Modifier.weight(1f),
        ) {
            Text(id, style = AppTheme.typography.titleSmall, color = colors.onBackground, modifier = Modifier.align(Alignment.CenterVertically))
            badges.forEach { LumeBadge(it.text, it.tone, Modifier.align(Alignment.CenterVertically), dot = it.dot) }
        }
        if (selected) {
            Spacer(Modifier.width(AppTheme.spacing.xs))
            Icon(LumeIcons.Check, contentDescription = null, tint = colors.primary, modifier = Modifier.size(AppTheme.sizes.icon))
        }
    }
}

/** Linhas de esqueleto (carregando), paradas: sem shimmer, então valem com "remover animações". */
@Composable
fun LumeSkeletonRows(count: Int, modifier: Modifier = Modifier) {
    Column(modifier.fillMaxWidth().clearAndSetSemantics { }, verticalArrangement = Arrangement.spacedBy(AppTheme.spacing.xs)) {
        repeat(count) {
            Box(
                Modifier
                    .fillMaxWidth()
                    .height(AppTheme.sizes.skeletonRow)
                    .background(AppTheme.colors.surfaceContainer, AppTheme.shapes.md),
            )
        }
    }
}

/**
 * Folha do seletor de modelos (§5.2), no padrão do [LumeAssistSheet]: `scrim`, handle, `surfaceRaised`
 * com raio grande no topo, título + contexto, busca por nome, [content] (lista, carregando, vazio ou
 * erro) e um rodapé discreto com uma ação de texto. Até `panelSheetMaxWidth`, centralizada. Voltar
 * ou tocar fora fecha.
 */
@Composable
fun LumeModelPickerSheet(
    title: String,
    context: String,
    searchLabel: String,
    searchPlaceholder: String,
    query: String,
    onQuery: (String) -> Unit,
    closeDescription: String,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
    footerAction: String? = null,
    onFooterAction: (() -> Unit)? = null,
    content: @Composable ColumnScope.() -> Unit,
) {
    val colors = AppTheme.colors
    BackHandler(onBack = onDismiss)
    Box(modifier.fillMaxSize(), contentAlignment = Alignment.BottomCenter) {
        Box(
            Modifier
                .fillMaxSize()
                .background(colors.scrim.copy(alpha = AppTheme.gesture.scrimRestAlpha))
                .clickable(
                    interactionSource = remember { MutableInteractionSource() },
                    indication = null,
                    onClickLabel = closeDescription,
                    role = Role.Button,
                    onClick = onDismiss,
                ),
        )
        Surface(
            shape = AppTheme.shapes.sheet,
            color = colors.surfaceRaised,
            contentColor = colors.onBackground,
            modifier = Modifier
                .widthIn(max = AppTheme.sizes.panelSheetMaxWidth)
                .fillMaxWidth()
                .shadow(AppTheme.spacing.xl, AppTheme.shapes.sheet, ambientColor = colors.scrim, spotColor = colors.scrim),
        ) {
            Column(
                Modifier
                    .navigationBarsPadding()
                    .imePadding()
                    .padding(start = AppTheme.spacing.md, end = AppTheme.spacing.md, bottom = AppTheme.spacing.sm),
                // A folha fica fora do contêiner com os insets: aplica a barra de navegação e o teclado.
            ) {
                Box(Modifier.fillMaxWidth().height(AppTheme.sizes.touchTarget - AppTheme.spacing.md), contentAlignment = Alignment.Center) {
                    Box(Modifier.size(AppTheme.sizes.handleWidth, AppTheme.sizes.handleHeight).background(colors.outlineStrong, AppTheme.shapes.pill))
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text(title, style = AppTheme.typography.titleLarge, color = colors.onBackground, modifier = Modifier.semantics { heading() })
                        Text(context, style = AppTheme.typography.bodySmall, color = colors.muted)
                    }
                    LumeIconButton(LumeIcons.Close, closeDescription, onDismiss, container = colors.transparent, elevated = false)
                }
                Spacer(Modifier.height(AppTheme.spacing.sm))
                LumeTextField(
                    value = query,
                    onValueChange = onQuery,
                    label = searchLabel,
                    placeholder = searchPlaceholder,
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search, autoCorrectEnabled = false),
                )
                Spacer(Modifier.height(AppTheme.spacing.sm))
                Column(
                    verticalArrangement = Arrangement.spacedBy(AppTheme.spacing.xs),
                    modifier = Modifier
                        .heightIn(max = AppTheme.sizes.pickerListMaxHeight)
                        .verticalScroll(rememberScrollState())
                        .selectableGroup(),
                    content = content,
                )
                if (footerAction != null && onFooterAction != null) {
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                        LumeTextAction(footerAction, onFooterAction, color = colors.primary)
                    }
                }
            }
        }
    }
}

/** Diálogo de confirmação (ex.: "Descartar alterações?"): título, texto e botões empilhados. */
@Composable
fun LumeConfirmDialog(
    title: String,
    body: String,
    onDismiss: () -> Unit,
    buttons: @Composable ColumnScope.() -> Unit,
) {
    Dialog(onDismissRequest = onDismiss) {
        LumeCard(color = AppTheme.colors.surfaceRaised) {
            Text(title, style = AppTheme.typography.titleLarge, color = AppTheme.colors.onBackground, modifier = Modifier.semantics { heading() })
            Spacer(Modifier.height(AppTheme.spacing.xs))
            Text(body, style = AppTheme.typography.bodyMedium, color = AppTheme.colors.muted)
            Spacer(Modifier.height(AppTheme.spacing.md))
            Column(verticalArrangement = Arrangement.spacedBy(AppTheme.spacing.xs), content = buttons)
        }
    }
}
