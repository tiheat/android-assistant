package com.tiago.androidassistant.ui.designsystem

import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.StartOffset
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Icon
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.State
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.draw.scale
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.withStyle

// ---------------------------------------------------------------------------------------------
// Tons
// ---------------------------------------------------------------------------------------------

@Composable
fun LumeTone.container(): Color = with(AppTheme.colors) {
    when (this@container) {
        LumeTone.NEUTRAL -> surfaceContainer
        LumeTone.PRIMARY -> primaryContainer
        LumeTone.SUCCESS -> successContainer
        LumeTone.SECONDARY -> secondaryContainer
        LumeTone.TERTIARY -> tertiaryContainer
        LumeTone.WARNING -> warningContainer
        LumeTone.ERROR -> errorContainer
    }
}

@Composable
fun LumeTone.onContainer(): Color = with(AppTheme.colors) {
    when (this@onContainer) {
        LumeTone.NEUTRAL -> muted
        LumeTone.PRIMARY -> onPrimaryContainer
        LumeTone.SUCCESS -> onSuccessContainer
        LumeTone.SECONDARY -> onSecondaryContainer
        LumeTone.TERTIARY -> onTertiaryContainer
        LumeTone.WARNING -> onWarningContainer
        LumeTone.ERROR -> onErrorContainer
    }
}

@Composable
fun LumeTone.accent(): Color = with(AppTheme.colors) {
    when (this@accent) {
        LumeTone.NEUTRAL -> muted
        LumeTone.PRIMARY -> primary
        LumeTone.SUCCESS -> success
        LumeTone.SECONDARY -> secondary
        LumeTone.TERTIARY -> tertiary
        LumeTone.WARNING -> warning
        LumeTone.ERROR -> error
    }
}

// ---------------------------------------------------------------------------------------------
// Fundo e estrutura
// ---------------------------------------------------------------------------------------------

/**
 * Fundo da tela com os brilhos orgânicos `glowA` (topo direito) e `glowB` (base esquerda).
 *
 * Com [animate] (só em primeiro plano e sem "remover animações", ver [rememberAmbientMotionEnabled]),
 * os dois círculos derivam devagar e "respiram" em períodos diferentes (tokens `backdrop*` de
 * [LumeMotion]). O valor animado é lido só na fase de desenho (sem recomposição); sem [animate] o
 * desenho é o estático de sempre.
 */
@Composable
fun LumeBackground(
    modifier: Modifier = Modifier,
    animate: Boolean = rememberAmbientMotionEnabled(),
    content: @Composable BoxScope.() -> Unit,
) {
    val colors = AppTheme.colors
    val motion = AppTheme.motion
    val phaseA = rememberBackdropPhase(animate, motion.backdropDriftAMs)
    val phaseB = rememberBackdropPhase(animate, motion.backdropDriftBMs)
    Box(
        modifier = modifier
            .fillMaxSize()
            .background(colors.background)
            .drawWithCache {
                val r = size.maxDimension * 0.75f
                val rB = r * 0.7f
                val baseA = Offset(size.width, 0f)
                val baseB = Offset(0f, size.height * 0.85f)
                val drift = size.maxDimension * motion.backdropDriftFraction
                // Brushes em coordenadas locais (centro na origem); o círculo é transladado/escalado ao desenhar.
                val brushA = Brush.radialGradient(listOf(colors.glowA, colors.glowA.copy(alpha = 0f)), center = Offset.Zero, radius = r)
                val brushB = Brush.radialGradient(listOf(colors.glowB, colors.glowB.copy(alpha = 0f)), center = Offset.Zero, radius = rB)
                onDrawBehind {
                    val a = phaseA.value
                    val b = phaseB.value
                    // Fase 0..1: cada círculo se afasta do canto (para dentro da tela) e volta.
                    withTransform({
                        translate(baseA.x - drift * a, baseA.y + drift * a)
                        scale(1f + motion.backdropBreathScale * a, 1f + motion.backdropBreathScale * a, Offset.Zero)
                    }) { drawCircle(brushA, radius = r, center = Offset.Zero) }
                    withTransform({
                        translate(baseB.x + drift * b, baseB.y - drift * b)
                        scale(1f + motion.backdropBreathScale * b, 1f + motion.backdropBreathScale * b, Offset.Zero)
                    }) { drawCircle(brushB, radius = rB, center = Offset.Zero) }
                }
            },
        content = content,
    )
}

/** Fase 0..1 (vai e volta) de um círculo do fundo; constante 0 quando [animate] é falso. */
@Composable
private fun rememberBackdropPhase(animate: Boolean, periodMs: Int): State<Float> {
    if (!animate) return remember { mutableStateOf(0f) }
    return rememberInfiniteTransition(label = "lume-backdrop").animateFloat(
        initialValue = 0f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(tween(periodMs, easing = FastOutSlowInEasing), RepeatMode.Reverse),
        label = "backdrop-$periodMs",
    )
}

/** Texto com estilo/cor de tokens (atalho para não repetir `AppTheme`). */
@Composable
fun LumeText(
    text: String,
    style: TextStyle,
    modifier: Modifier = Modifier,
    color: Color = AppTheme.colors.onBackground,
    textAlign: TextAlign? = null,
    maxLines: Int = Int.MAX_VALUE,
) {
    Text(text = text, style = style, color = color, textAlign = textAlign, maxLines = maxLines, modifier = modifier)
}

/** Texto com trechos em destaque: `**assim**` vira o peso de [LumeTypography.emphasis]. */
@Composable
fun LumeRichText(
    text: String,
    style: TextStyle,
    modifier: Modifier = Modifier,
    color: Color = AppTheme.colors.muted,
    emphasisColor: Color = AppTheme.colors.onBackground,
    textAlign: TextAlign? = null,
) {
    val emphasis = AppTheme.typography.emphasis
    Text(
        text = remember(text, emphasisColor) { boldMarkup(text, SpanStyle(fontWeight = emphasis.fontWeight, color = emphasisColor)) },
        style = style,
        color = color,
        textAlign = textAlign,
        modifier = modifier,
    )
}

internal fun boldMarkup(text: String, span: SpanStyle): AnnotatedString = buildAnnotatedString {
    val parts = text.split("**")
    parts.forEachIndexed { i, part -> if (i % 2 == 1) withStyle(span) { append(part) } else append(part) }
}

/** Rótulo de seção em caixa alta ("APARÊNCIA", "VOCÊ"). */
@Composable
fun LumeSectionLabel(text: String, modifier: Modifier = Modifier, color: Color = AppTheme.colors.muted) {
    Text(
        text = text.uppercase(),
        style = AppTheme.typography.labelSmall,
        color = color,
        modifier = modifier.semantics { heading() },
    )
}

@Composable
fun LumeDivider(modifier: Modifier = Modifier) {
    Box(modifier.fillMaxWidth().height(AppTheme.sizes.divider).background(AppTheme.colors.outline))
}

@Composable
fun LumeVSpace(height: androidx.compose.ui.unit.Dp) = Spacer(Modifier.height(height))

@Composable
fun LumeHSpace(width: androidx.compose.ui.unit.Dp) = Spacer(Modifier.width(width))

// ---------------------------------------------------------------------------------------------
// Botões
// ---------------------------------------------------------------------------------------------

enum class LumeButtonVariant { PRIMARY, SOFT, WARM, MUTE, DANGER }

/** Botão pill (seção 11): primary/soft/warm/mute; 52 dp (48 dp compacto/painel). */
@Composable
fun LumeButton(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    variant: LumeButtonVariant = LumeButtonVariant.PRIMARY,
    icon: ImageVector? = null,
    enabled: Boolean = true,
    compact: Boolean = false,
) {
    val colors = AppTheme.colors
    val (container, content, border) = when (variant) {
        LumeButtonVariant.PRIMARY -> Triple(colors.primary, colors.onPrimary, null)
        LumeButtonVariant.SOFT -> Triple(colors.surface, colors.onBackground, colors.outlineStrong)
        LumeButtonVariant.WARM -> Triple(colors.primaryContainer, colors.onPrimaryContainer, null)
        LumeButtonVariant.MUTE -> Triple(colors.transparent, colors.muted, null)
        LumeButtonVariant.DANGER -> Triple(colors.errorContainer, colors.onErrorContainer, null)
    }
    val interaction = remember { MutableInteractionSource() }
    val pressed by interaction.collectIsPressedAsState()
    val scale by animateFloatAsState(if (pressed) 0.98f else 1f, AppTheme.animations.press(), label = "press")
    val shape = AppTheme.shapes.pill
    Surface(
        onClick = onClick,
        enabled = enabled,
        shape = shape,
        color = container,
        contentColor = content,
        border = border?.let { BorderStroke(AppTheme.sizes.borderThin, it) },
        interactionSource = interaction,
        modifier = modifier
            .scale(scale)
            .alpha(if (enabled) 1f else 0.45f)
            .then(if (variant == LumeButtonVariant.PRIMARY && enabled) Modifier.shadow(AppTheme.spacing.xs, shape, ambientColor = colors.primary, spotColor = colors.primary) else Modifier)
            .heightIn(min = if (compact) AppTheme.sizes.buttonCompactHeight else AppTheme.sizes.buttonHeight),
    ) {
        Row(
            horizontalArrangement = Arrangement.Center,
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier.padding(horizontal = AppTheme.spacing.lg, vertical = AppTheme.spacing.xs),
        ) {
            if (icon != null) {
                Icon(icon, contentDescription = null, modifier = Modifier.size(AppTheme.sizes.iconSmall))
                Spacer(Modifier.width(AppTheme.spacing.xs))
            }
            Text(text, style = AppTheme.typography.labelLarge, textAlign = TextAlign.Center)
        }
    }
}

/** Ação em texto (ex.: "Limpar", "Abrir ajustes") com alvo de toque ≥ 48 dp. */
@Composable
fun LumeTextAction(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    color: Color = AppTheme.colors.muted,
    underline: Boolean = false,
    enabled: Boolean = true,
) {
    Box(
        contentAlignment = Alignment.Center,
        modifier = modifier
            .minimumInteractiveComponentSize()
            .clip(AppTheme.shapes.pill)
            .clickable(enabled = enabled, role = Role.Button, onClick = onClick)
            .alpha(if (enabled) 1f else 0.45f)
            .padding(horizontal = AppTheme.spacing.xs),
    ) {
        Text(
            text = text,
            style = AppTheme.typography.labelLarge.copy(textDecoration = if (underline) TextDecoration.Underline else null),
            color = color,
        )
    }
}

/** Botão circular de ícone: 44 dp visível, 48 dp de alvo. */
@Composable
fun LumeIconButton(
    icon: ImageVector,
    contentDescription: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    container: Color = AppTheme.colors.surface,
    content: Color = AppTheme.colors.onBackground,
    elevated: Boolean = true,
) {
    Box(modifier = modifier.size(AppTheme.sizes.touchTarget), contentAlignment = Alignment.Center) {
        Surface(
            onClick = onClick,
            shape = AppTheme.shapes.circle,
            color = container,
            contentColor = content,
            shadowElevation = if (elevated) AppTheme.spacing.xxs else AppTheme.spacing.none,
            modifier = Modifier.size(AppTheme.sizes.iconButton),
        ) {
            Box(contentAlignment = Alignment.Center) {
                Icon(icon, contentDescription = contentDescription, modifier = Modifier.size(AppTheme.sizes.icon))
            }
        }
    }
}

// ---------------------------------------------------------------------------------------------
// Selos, cartões e avisos
// ---------------------------------------------------------------------------------------------

/**
 * Selo de estado do Lume (pill): ponto ou mini ondas (3 barras) + texto; anuncia [text] como estado.
 * Segue a cor fixa do tema (família `primary`), igual ao orbe, em todos os estados: o estado vai só no texto.
 */
@Composable
fun LumeStatusChip(
    text: String,
    modifier: Modifier = Modifier,
    waves: Boolean = false,
    wavesMoving: Boolean = false,
    animate: Boolean = rememberAmbientMotionEnabled(),
) {
    val fg = AppTheme.colors.onPrimaryContainer
    val dot = fg
    Surface(
        shape = AppTheme.shapes.pill,
        color = AppTheme.colors.primaryContainer,
        contentColor = fg,
        modifier = modifier
            .heightIn(min = AppTheme.sizes.chipHeight)
            .semantics { stateDescription = text },
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier.padding(horizontal = AppTheme.spacing.md, vertical = AppTheme.spacing.xs - AppTheme.spacing.hairline),
        ) {
            val glyph = AppTheme.sizes.iconTiny
            if (waves) {
                LumeWavesGlyph(dot, moving = wavesMoving && animate, modifier = Modifier.size(glyph))
            } else {
                Box(Modifier.size(AppTheme.sizes.chipDot).background(dot, AppTheme.shapes.circle))
            }
            Spacer(Modifier.width(AppTheme.spacing.xs))
            Text(text, style = AppTheme.typography.labelMedium, color = fg)
        }
    }
}

/**
 * Mini ondas de "ouvindo" (3 barras): o glifo do selo de escuta e do botão do composer ouvindo
 * (ADR 0031). [moving] só com a animação ligada; parado, barras na altura base.
 */
@Composable
internal fun LumeWavesGlyph(color: Color, moving: Boolean, modifier: Modifier = Modifier) {
    val scales = rememberChipWaveScales(moving)
    Canvas(modifier) {
        val w = size.width / 5
        val heights = floatArrayOf(0.55f, 0.85f, 0.65f)
        for (i in 0..2) {
            val x = w * (1 + i * 1.5f)
            // Leitura do State só na fase de desenho: anima sem recompor.
            val h = size.height * heights[i] * scales[i].value
            drawLine(color, Offset(x, (size.height - h) / 2), Offset(x, (size.height + h) / 2), strokeWidth = w * 0.9f, cap = StrokeCap.Round)
        }
    }
}

private val StaticWaveScale: State<Float> = object : State<Float> { override val value: Float = 1f }

/** Escala de altura das 3 barras do selo: estática (1) ou em onda defasada enquanto [moving]. */
@Composable
private fun rememberChipWaveScales(moving: Boolean): List<State<Float>> {
    if (!moving) return remember { List(3) { StaticWaveScale } }
    val motion = AppTheme.motion
    val transition = rememberInfiniteTransition(label = "lume-chip-waves")
    return List(3) { i ->
        transition.animateFloat(
            initialValue = motion.chipWaveMinScale,
            targetValue = 1f,
            animationSpec = infiniteRepeatable(
                tween(motion.chipWaveMs / 2, easing = FastOutSlowInEasing),
                RepeatMode.Reverse,
                StartOffset(i * motion.chipWaveStaggerMs),
            ),
            label = "lume-chip-wave-$i",
        )
    }
}

/** Selo pequeno ("Ativo", "4 temas", "Salva"). */
@Composable
fun LumeBadge(text: String, tone: LumeTone, modifier: Modifier = Modifier, dot: Boolean = false) {
    Surface(shape = AppTheme.shapes.pill, color = tone.container(), contentColor = tone.onContainer(), modifier = modifier) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier.padding(horizontal = AppTheme.spacing.sm, vertical = AppTheme.spacing.xxs),
        ) {
            if (dot) {
                Box(Modifier.size(AppTheme.sizes.chipDot).background(tone.accent(), AppTheme.shapes.circle))
                Spacer(Modifier.width(AppTheme.spacing.xs - AppTheme.spacing.hairline))
            }
            Text(text, style = AppTheme.typography.labelMedium)
        }
    }
}

/** Cartão padrão: `surface` + borda `line`, raio 26 dp, sombra suave e1. */
@Composable
fun LumeCard(
    modifier: Modifier = Modifier,
    selected: Boolean = false,
    contentPadding: PaddingValues = PaddingValues(AppTheme.spacing.cardPadding),
    color: Color = AppTheme.colors.surface,
    content: @Composable ColumnScope.() -> Unit,
) {
    val colors = AppTheme.colors
    val shape = AppTheme.shapes.cardLarge
    Surface(
        shape = shape,
        color = color,
        contentColor = colors.onBackground,
        border = BorderStroke(
            if (selected) AppTheme.sizes.borderSelected else AppTheme.sizes.borderThin,
            if (selected) colors.primary else colors.outline,
        ),
        modifier = modifier
            .fillMaxWidth()
            .shadow(AppTheme.spacing.xxs, shape, ambientColor = colors.scrim, spotColor = colors.scrim),
    ) {
        Column(modifier = Modifier.padding(contentPadding), content = content)
    }
}

/** Quadrado de ícone tonal (38 dp) dos cartões. */
@Composable
fun LumeIconTile(icon: ImageVector, tone: LumeTone, modifier: Modifier = Modifier) {
    Box(
        contentAlignment = Alignment.Center,
        modifier = modifier
            .size(AppTheme.sizes.iconTile)
            .background(tone.container(), AppTheme.shapes.sm),
    ) {
        Icon(icon, contentDescription = null, tint = tone.onContainer(), modifier = Modifier.size(AppTheme.sizes.iconSmall))
    }
}

/**
 * Aviso tonal (warning/error/success): ícone + título opcional + texto + ação em texto.
 * Copy de erro: título do que houve + instrução útil + ação objetiva.
 */
@Composable
fun LumeNotice(
    text: String,
    tone: LumeTone,
    modifier: Modifier = Modifier,
    title: String? = null,
    icon: ImageVector? = when (tone) {
        LumeTone.ERROR, LumeTone.WARNING -> LumeIcons.Warning
        LumeTone.SUCCESS -> LumeIcons.Check
        else -> null
    },
    actionLabel: String? = null,
    onAction: (() -> Unit)? = null,
) {
    val fg = tone.onContainer()
    Surface(
        shape = AppTheme.shapes.notice,
        color = tone.container(),
        contentColor = fg,
        border = BorderStroke(AppTheme.sizes.borderThin, tone.accent().copy(alpha = 0.22f)),
        modifier = modifier.fillMaxWidth(),
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier.padding(horizontal = AppTheme.spacing.md, vertical = AppTheme.spacing.noticePadding),
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Row(verticalAlignment = Alignment.Top) {
                    if (icon != null) {
                        Icon(icon, contentDescription = null, modifier = Modifier.padding(top = AppTheme.spacing.hairline).size(AppTheme.sizes.iconSmall))
                        Spacer(Modifier.width(AppTheme.spacing.sm))
                    }
                    Column {
                        if (title != null) {
                            Text(title, style = AppTheme.typography.titleSmall, color = fg)
                            Spacer(Modifier.height(AppTheme.spacing.xxs))
                        }
                        Text(text, style = AppTheme.typography.bodySmall, color = fg)
                    }
                }
            }
            if (actionLabel != null && onAction != null) {
                Spacer(Modifier.width(AppTheme.spacing.xs))
                LumeTextAction(actionLabel, onAction, color = fg, underline = tone == LumeTone.ERROR)
            }
        }
    }
}

// ---------------------------------------------------------------------------------------------
// Controles
// ---------------------------------------------------------------------------------------------

@Composable
fun LumeSwitch(checked: Boolean, onCheckedChange: ((Boolean) -> Unit)?, modifier: Modifier = Modifier, enabled: Boolean = true) {
    val colors = AppTheme.colors
    Switch(
        checked = checked,
        onCheckedChange = onCheckedChange,
        enabled = enabled,
        modifier = modifier,
        colors = SwitchDefaults.colors(
            checkedThumbColor = colors.surface,
            checkedTrackColor = colors.primary,
            checkedBorderColor = colors.primary,
            uncheckedThumbColor = colors.surface,
            uncheckedTrackColor = colors.outlineStrong,
            uncheckedBorderColor = colors.outlineStrong,
        ),
    )
}

/** Linha de cartão com ícone, título, descrição e switch; a linha inteira alterna. */
@Composable
fun LumeSwitchRow(
    title: String,
    description: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
    icon: ImageVector,
    tone: LumeTone,
    modifier: Modifier = Modifier,
) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = modifier
            .fillMaxWidth()
            .toggleable(value = checked, role = Role.Switch, onValueChange = onCheckedChange),
    ) {
        LumeIconTile(icon, tone)
        Spacer(Modifier.width(AppTheme.spacing.sm))
        Column(Modifier.weight(1f)) {
            Text(title, style = AppTheme.typography.titleMedium, color = AppTheme.colors.onBackground)
            Spacer(Modifier.height(AppTheme.spacing.hairline))
            Text(description, style = AppTheme.typography.bodySmall, color = AppTheme.colors.muted)
        }
        Spacer(Modifier.width(AppTheme.spacing.sm))
        LumeSwitch(checked = checked, onCheckedChange = null)
    }
}

/** Campo de texto Lume: rótulo acima, `surface` + borda, raio 18 dp, ajuda/erro abaixo. */
@Composable
fun LumeTextField(
    value: String,
    onValueChange: (String) -> Unit,
    label: String,
    modifier: Modifier = Modifier,
    placeholder: String? = null,
    supporting: String? = null,
    isError: Boolean = false,
    singleLine: Boolean = true,
    minLines: Int = 1,
    maxLines: Int = if (singleLine) 1 else Int.MAX_VALUE,
    visualTransformation: VisualTransformation = VisualTransformation.None,
    keyboardOptions: KeyboardOptions = KeyboardOptions.Default,
    trailingLabel: @Composable (() -> Unit)? = null,
) {
    val colors = AppTheme.colors
    var focused by remember { mutableStateOf(false) }
    val borderColor = when {
        isError -> colors.error
        focused -> colors.primary
        else -> colors.outlineStrong
    }
    Column(modifier = modifier.fillMaxWidth()) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(label, style = AppTheme.typography.labelMedium, color = if (focused) colors.primary else colors.muted, modifier = Modifier.weight(1f))
            trailingLabel?.invoke()
        }
        Spacer(Modifier.height(AppTheme.spacing.xs - AppTheme.spacing.hairline))
        BasicTextField(
            value = value,
            onValueChange = onValueChange,
            singleLine = singleLine,
            minLines = minLines,
            maxLines = maxLines,
            visualTransformation = visualTransformation,
            keyboardOptions = keyboardOptions,
            textStyle = AppTheme.typography.bodyLarge.copy(color = colors.onBackground),
            cursorBrush = SolidColor(colors.primary),
            modifier = Modifier
                .fillMaxWidth()
                .onFocusChanged { focused = it.isFocused },
            decorationBox = { inner ->
                Box(
                    contentAlignment = Alignment.CenterStart,
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = AppTheme.sizes.buttonCompactHeight)
                        .background(colors.surface, AppTheme.shapes.md)
                        .border(if (focused || isError) AppTheme.sizes.borderSelected else AppTheme.sizes.borderThin, borderColor, AppTheme.shapes.md)
                        .padding(horizontal = AppTheme.spacing.md - AppTheme.spacing.hairline, vertical = AppTheme.spacing.sm - AppTheme.spacing.hairline / 2),
                ) {
                    if (value.isEmpty() && placeholder != null) {
                        Text(placeholder, style = AppTheme.typography.bodyMedium, color = colors.muted)
                    }
                    inner()
                }
            },
        )
        if (supporting != null) {
            Spacer(Modifier.height(AppTheme.spacing.xxs))
            Text(supporting, style = AppTheme.typography.bodySmall, color = if (isError) colors.onErrorContainer else colors.muted)
        }
    }
}

/** Opção do controle segmentado. */
data class LumeSegment(val label: String, val icon: ImageVector? = null)

/** Controle segmentado (Sistema / Claro / Escuro): trilho `surface2`, selecionado `primary-soft`. */
@Composable
fun LumeSegmented(options: List<LumeSegment>, selectedIndex: Int, onSelect: (Int) -> Unit, modifier: Modifier = Modifier) {
    val colors = AppTheme.colors
    Row(
        modifier = modifier
            .fillMaxWidth()
            .background(colors.surfaceContainer, AppTheme.shapes.pill)
            .padding(AppTheme.spacing.xxs)
            .selectableGroup(),
    ) {
        options.forEachIndexed { index, option ->
            val selected = index == selectedIndex
            Row(
                horizontalArrangement = Arrangement.Center,
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier
                    .weight(1f)
                    .heightIn(min = AppTheme.sizes.touchTarget)
                    .clip(AppTheme.shapes.pill)
                    .then(
                        if (selected) {
                            Modifier
                                .background(colors.primaryContainer, AppTheme.shapes.pill)
                                .border(AppTheme.sizes.borderThin, colors.primary.copy(alpha = 0.35f), AppTheme.shapes.pill)
                        } else {
                            Modifier
                        },
                    )
                    .selectable(selected = selected, role = Role.RadioButton, onClick = { onSelect(index) }),
            ) {
                val fg = if (selected) colors.onPrimaryContainer else colors.muted
                if (option.icon != null) {
                    Icon(option.icon, contentDescription = null, tint = fg, modifier = Modifier.size(AppTheme.sizes.iconSmall))
                    Spacer(Modifier.width(AppTheme.spacing.xs - AppTheme.spacing.hairline))
                }
                Text(option.label, style = AppTheme.typography.labelLarge, color = fg)
            }
        }
    }
}

/**
 * Cartão de tema: prévia clara/escura do tema com mini orbe, nome, 3 bolinhas (primária,
 * secundária, terciária) e selo de seleção.
 */
@Composable
fun LumeThemeCard(
    themeId: LumeThemeId,
    name: String,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = AppTheme.colors
    val light = LumeThemeCatalog.theme(themeId, isDark = false)
    val dark = LumeThemeCatalog.theme(themeId, isDark = true)
    val swatch = if (AppTheme.isDark) dark else light
    val shape = AppTheme.shapes.notice
    Column(
        modifier = modifier
            .clip(shape)
            .border(if (selected) AppTheme.sizes.borderSelected else AppTheme.sizes.borderThin, if (selected) colors.primary else colors.outline, shape)
            .background(colors.surface, shape)
            .selectable(selected = selected, role = Role.RadioButton, onClick = onClick)
            .padding(AppTheme.spacing.xs),
    ) {
        Canvas(
            Modifier
                .fillMaxWidth()
                .height(AppTheme.sizes.themeSwatch)
                .clip(AppTheme.shapes.sm),
        ) {
            drawRect(light.background)
            drawRect(dark.background, topLeft = Offset(size.width * 0.55f, 0f), size = Size(size.width * 0.45f, size.height))
            val r = size.height * 0.32f
            val c = Offset(size.width * 0.5f, size.height / 2)
            drawCircle(Brush.radialGradient(listOf(light.orb.lumeA, light.orb.lumeB), center = c - Offset(r * 0.4f, r * 0.4f), radius = r * 1.8f), radius = r, center = c)
        }
        Spacer(Modifier.height(AppTheme.spacing.xs))
        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(horizontal = AppTheme.spacing.xxs)) {
            Text(name, style = AppTheme.typography.titleMedium, color = colors.onBackground, modifier = Modifier.weight(1f))
            if (selected) {
                Box(
                    contentAlignment = Alignment.Center,
                    modifier = Modifier.size(AppTheme.sizes.icon + AppTheme.spacing.xxs).background(colors.primary, AppTheme.shapes.circle),
                ) {
                    Icon(LumeIcons.Check, contentDescription = null, tint = colors.onPrimary, modifier = Modifier.size(AppTheme.sizes.iconTiny))
                }
            }
        }
        Spacer(Modifier.height(AppTheme.spacing.xs - AppTheme.spacing.hairline))
        Row(horizontalArrangement = Arrangement.spacedBy(AppTheme.spacing.xxs), modifier = Modifier.padding(horizontal = AppTheme.spacing.xxs, vertical = AppTheme.spacing.hairline)) {
            for (dot in listOf(swatch.primary, swatch.secondary, swatch.tertiary)) {
                Box(Modifier.size(AppTheme.sizes.themeDot).background(dot, AppTheme.shapes.circle))
            }
        }
    }
}

/** Barra de progresso real (download dos modelos), na cor fixa do Lume do tema. */
@Composable
fun LumeProgressBar(progress: Float, modifier: Modifier = Modifier) {
    val track = AppTheme.colors.surfaceContainer
    val fill = AppTheme.colors.orb.lumeB
    Canvas(
        modifier
            .fillMaxWidth()
            .height(AppTheme.sizes.progressHeight)
            .clip(AppTheme.shapes.pill),
    ) {
        drawRect(track)
        drawRect(fill, size = Size(size.width * progress.coerceIn(0f, 1f), size.height))
    }
}

// ---------------------------------------------------------------------------------------------
// Conversa
// ---------------------------------------------------------------------------------------------

/**
 * Bolha de conversa: usuário em `primary` alinhado à direita (cantos 24/24/8/24); assistente em
 * `surface` + borda à esquerda (24/24/24/8) com mini orbe. [streaming] mostra os pontinhos.
 */
@Composable
fun LumeMessageBubble(
    roleLabel: String,
    text: String,
    isUser: Boolean,
    modifier: Modifier = Modifier,
    statusText: String? = null,
    streaming: Boolean = false,
) {
    val colors = AppTheme.colors
    Column(
        modifier = modifier.fillMaxWidth(),
        horizontalAlignment = if (isUser) Alignment.End else Alignment.Start,
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            if (!isUser) {
                LumeOrb(LumeOrbPhase.IDLE, AppTheme.sizes.orbAvatar, ringed = false, showFace = false, animate = false)
                Spacer(Modifier.width(AppTheme.spacing.xs - AppTheme.spacing.hairline))
            }
            LumeSectionLabel(roleLabel)
        }
        Spacer(Modifier.height(AppTheme.spacing.xs - AppTheme.spacing.hairline))
        Surface(
            shape = if (isUser) AppTheme.shapes.bubbleUser else AppTheme.shapes.bubbleAssistant,
            color = if (isUser) colors.primary else colors.surface,
            contentColor = if (isUser) colors.onPrimary else colors.onBackground,
            border = if (isUser) null else BorderStroke(AppTheme.sizes.borderThin, colors.outline),
            modifier = Modifier.animateContentSize(AppTheme.animations.content()),
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.padding(horizontal = AppTheme.spacing.md, vertical = AppTheme.spacing.sm),
            ) {
                if (text.isNotEmpty()) {
                    Text(text, style = AppTheme.typography.bodyLarge, modifier = Modifier.weight(1f, fill = false))
                }
                if (streaming) {
                    if (text.isNotEmpty()) Spacer(Modifier.width(AppTheme.spacing.xs))
                    LumeTypingDots(color = colors.primary)
                }
            }
        }
        if (statusText != null) {
            Spacer(Modifier.height(AppTheme.spacing.xxs))
            Text(statusText, style = AppTheme.typography.bodySmall, color = colors.muted, modifier = Modifier.padding(horizontal = AppTheme.spacing.xxs))
        }
    }
}

/** Três pontos estáticos de "digitando" (a bolha já cresce com o texto chegando). */
@Composable
fun LumeTypingDots(color: Color, modifier: Modifier = Modifier) {
    Canvas(modifier.size(width = AppTheme.sizes.iconSmall + AppTheme.spacing.xs, height = AppTheme.sizes.iconTiny)) {
        val r = size.height * 0.2f
        for (i in 0..2) drawCircle(color.copy(alpha = 1f - i * 0.15f), r, Offset(r + i * (size.width - 2 * r) / 2, size.height / 2))
    }
}

/**
 * Ação do botão circular do composer (um só slot, ADR 0031/issue #94): [SEND] com texto digitado;
 * sem texto, [VOICE] (microfone: começa a captura), [LISTENING] (ouvindo/transcrevendo, mini ondas
 * animadas; tocar cancela) ou [STOP] (pensando/falando; tocar para).
 */
enum class LumeComposerButton { SEND, VOICE, LISTENING, STOP }

/** Composer pílula com o botão circular do [button] (enviar, voz, ouvindo ou Parar). */
@Composable
fun LumeComposer(
    value: String,
    onValueChange: (String) -> Unit,
    placeholder: String,
    button: LumeComposerButton,
    buttonDescription: String,
    onButton: () -> Unit,
    modifier: Modifier = Modifier,
    buttonEnabled: Boolean = true,
    animate: Boolean = rememberAmbientMotionEnabled(),
) {
    val colors = AppTheme.colors
    val shape = AppTheme.shapes.composer
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = modifier
            .fillMaxWidth()
            .defaultMinSize(minHeight = AppTheme.sizes.composerHeight)
            .shadow(AppTheme.spacing.xxs, shape, ambientColor = colors.scrim, spotColor = colors.scrim)
            .background(colors.surface, shape)
            .border(AppTheme.sizes.borderThin, colors.outline, shape)
            .padding(start = AppTheme.spacing.lg, end = AppTheme.spacing.xxs, top = AppTheme.spacing.xxs, bottom = AppTheme.spacing.xxs),
    ) {
        BasicTextField(
            value = value,
            onValueChange = onValueChange,
            maxLines = 4,
            textStyle = AppTheme.typography.bodyLarge.copy(color = colors.onBackground),
            cursorBrush = SolidColor(colors.primary),
            keyboardOptions = KeyboardOptions.Default,
            keyboardActions = KeyboardActions.Default,
            modifier = Modifier.weight(1f),
            decorationBox = { inner ->
                Box(contentAlignment = Alignment.CenterStart) {
                    if (value.isEmpty()) Text(placeholder, style = AppTheme.typography.bodyLarge, color = colors.muted)
                    inner()
                }
            },
        )
        Spacer(Modifier.width(AppTheme.spacing.xs))
        Box(Modifier.size(AppTheme.sizes.touchTarget), contentAlignment = Alignment.Center) {
            // Enviar e ouvindo em destaque (primary); voz e Parar no tom suave (o mesmo do Parar).
            val strong = button == LumeComposerButton.SEND || button == LumeComposerButton.LISTENING
            Surface(
                onClick = onButton,
                enabled = buttonEnabled,
                shape = AppTheme.shapes.circle,
                color = when {
                    !buttonEnabled -> colors.surfaceContainer
                    strong -> colors.primary
                    else -> colors.primaryContainer
                },
                contentColor = when {
                    !buttonEnabled -> colors.muted
                    strong -> colors.onPrimary
                    else -> colors.onPrimaryContainer
                },
                modifier = Modifier
                    .size(AppTheme.sizes.sendButton)
                    .semantics { contentDescription = buttonDescription },
            ) {
                Box(contentAlignment = Alignment.Center) {
                    when (button) {
                        LumeComposerButton.LISTENING -> LumeWavesGlyph(
                            LocalContentColor.current,
                            moving = animate,
                            modifier = Modifier.size(AppTheme.sizes.icon),
                        )
                        else -> Icon(
                            when (button) {
                                LumeComposerButton.SEND -> LumeIcons.ArrowUp
                                LumeComposerButton.VOICE -> LumeIcons.Mic
                                else -> LumeIcons.Stop
                            },
                            contentDescription = null,
                            modifier = Modifier.size(AppTheme.sizes.icon),
                        )
                    }
                }
            }
        }
    }
}

// ---------------------------------------------------------------------------------------------
// Configurações
// ---------------------------------------------------------------------------------------------

/** Cabeçalho de Configurações: voltar (44 dp) + título 23 sp + kicker opcional. */
@Composable
fun LumeTopBar(title: String, backDescription: String, onBack: () -> Unit, modifier: Modifier = Modifier, kicker: String? = null) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = modifier
            .fillMaxWidth()
            .heightIn(min = AppTheme.sizes.touchTarget + AppTheme.spacing.xs),
    ) {
        LumeIconButton(LumeIcons.ArrowBack, backDescription, onBack, container = AppTheme.colors.transparent, elevated = false)
        Spacer(Modifier.width(AppTheme.spacing.xs))
        Text(
            title,
            style = AppTheme.typography.headlineMedium,
            color = AppTheme.colors.onBackground,
            modifier = Modifier.weight(1f).semantics { heading() },
        )
        if (kicker != null) Text(kicker.uppercase(), style = AppTheme.typography.overline, color = AppTheme.colors.muted)
    }
}

/** Seção recolhível (ex.: "Passos para Samsung (One UI)"). */
@Composable
fun LumeExpandable(title: String, modifier: Modifier = Modifier, content: @Composable ColumnScope.() -> Unit) {
    // Saveable: aberta continua aberta depois de girar a tela (ADR 0032).
    var expanded by rememberSaveable { mutableStateOf(false) }
    val rotation by animateFloatAsState(if (expanded) 180f else 0f, AppTheme.animations.content(), label = "chevron")
    Column(modifier.fillMaxWidth().animateContentSize(AppTheme.animations.content())) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = AppTheme.sizes.touchTarget)
                .toggleable(value = expanded, role = Role.Button, onValueChange = { expanded = it }),
        ) {
            Text(title, style = AppTheme.typography.titleSmall, color = AppTheme.colors.muted, modifier = Modifier.weight(1f))
            Icon(LumeIcons.ExpandMore, contentDescription = null, tint = AppTheme.colors.muted, modifier = Modifier.size(AppTheme.sizes.icon).rotate(rotation))
        }
        if (expanded) content()
    }
}

/** Atalho para o conteúdo herdar a cor `on*` correta. */
@Composable
fun LumeContentColor(color: Color, content: @Composable () -> Unit) =
    CompositionLocalProvider(LocalContentColor provides color, content = content)

/** Linha de ações com espaçamento padrão. */
@Composable
fun LumeActionRow(modifier: Modifier = Modifier, content: @Composable RowScope.() -> Unit) {
    Row(
        horizontalArrangement = Arrangement.spacedBy(AppTheme.spacing.sm - AppTheme.spacing.hairline),
        verticalAlignment = Alignment.CenterVertically,
        modifier = modifier.fillMaxWidth(),
        content = content,
    )
}
