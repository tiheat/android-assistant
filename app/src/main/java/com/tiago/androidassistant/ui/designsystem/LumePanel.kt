package com.tiago.androidassistant.ui.designsystem

import androidx.compose.animation.core.Animatable
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.draggable
import androidx.compose.foundation.gestures.rememberDraggableState
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material3.Icon
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.testTag
import kotlinx.coroutines.launch

/**
 * Regras puras do gesto do painel (spec do painel, "Gestos e animação do swipe up"). Distâncias e
 * velocidades em dp e dp/s, positivas para cima.
 */
object PanelGesturePolicy {
    private val defaults = LumePanelGesture()

    /** `progress = clamp(-dy / 220 dp, 0, 1)`. */
    fun progress(dragUpDp: Float, rangeDp: Float = defaults.dragRange.value): Float = (dragUpDp / rangeDp).coerceIn(0f, 1f)

    /** Abre com ≥ 96 dp de arraste ou fling para cima ≥ 600 dp/s; senão volta com mola. */
    fun shouldOpen(
        dragUpDp: Float,
        velocityUpDpPerSec: Float,
        openDistanceDp: Float = defaults.openDistance.value,
        openVelocity: Float = defaults.openVelocity,
    ): Boolean = dragUpDp >= openDistanceDp || velocityUpDpPerSec >= openVelocity

    /** Escala da folha 1 → 0,96 durante o arraste. */
    fun scale(progress: Float): Float = 1f - (1f - defaults.minScale) * progress.coerceIn(0f, 1f)

    /** Opacidade do scrim 38% → 24% durante o arraste. */
    fun scrimAlpha(progress: Float): Float =
        defaults.scrimRestAlpha + (defaults.scrimDragAlpha - defaults.scrimRestAlpha) * progress.coerceIn(0f, 1f)
}

/** Identificadores de teste/semântica do painel. */
object LumePanelTags {
    const val SCRIM = "lume-panel-scrim"
    const val SHEET = "lume-panel-sheet"
    const val DRAG_HANDLE = "lume-panel-handle"
}

/**
 * Folha inferior do painel do assistente com scrim, gesto de arrastar para cima e animações.
 *
 * - Toque no scrim (ação acessível "[closeLabel]") ou [closeSignal] → [onDismissStart] já no início
 *   (cancelar/parar a fala), folha desce 28 dp e some (160 ms), depois [onDismissed].
 * - Arraste no topo (handle/cabeçalho, não rouba o scroll do conteúdo): a folha segue o dedo;
 *   ≥ 96 dp ou ≥ 600 dp/s confirma ([onOpen] depois da saída de 220 ms); senão volta com mola.
 * - [resetKey] diferente traz a folha de volta (ex.: desbloqueio cancelado).
 * - Ação acessível "[openLabel]" no topo equivale ao swipe.
 */
@Composable
fun LumeAssistSheet(
    closeLabel: String,
    openLabel: String,
    dragHint: String,
    releaseHint: String,
    onDismissStart: () -> Unit,
    onDismissed: () -> Unit,
    onOpen: () -> Unit,
    modifier: Modifier = Modifier,
    closeSignal: Int = 0,
    openSignal: Int = 0,
    resetKey: Int = 0,
    header: @Composable ColumnScope.() -> Unit,
    content: @Composable ColumnScope.() -> Unit,
    /** Botões opcionais no rodapé; o painel do assistente não tem nenhum (issue #94: só gestos). */
    actions: @Composable ColumnScope.() -> Unit = {},
) {
    val colors = AppTheme.colors
    val gesture = AppTheme.gesture
    val animations = AppTheme.animations
    val density = LocalDensity.current
    val scope = rememberCoroutineScope()
    val offset = remember { Animatable(0f) } // px, negativo = para cima
    val sheetAlpha = remember { Animatable(1f) }
    val scrimFactor = remember { Animatable(1f) }
    val shrink = remember { Animatable(0f) } // 0..1 até a escala de confirmação
    var busy by remember { mutableStateOf(false) }

    fun pxToDp(px: Float) = with(density) { px.toDp().value }
    val dragUpDp = pxToDp(-offset.value).coerceAtLeast(0f)
    val progress = PanelGesturePolicy.progress(dragUpDp)

    fun close() {
        if (busy) return
        busy = true
        onDismissStart()
        scope.launch {
            launch { scrimFactor.animateTo(0f, animations.scrimOut()) }
            launch { sheetAlpha.animateTo(0f, animations.closeSheet()) }
            offset.animateTo(with(density) { gesture.closeOffset.toPx() }, animations.closeSheet())
            onDismissed()
        }
    }

    fun confirmOpen() {
        if (busy) return
        busy = true
        scope.launch {
            launch { scrimFactor.animateTo(0f, animations.scrimOut()) }
            launch { shrink.animateTo(1f, animations.confirmSwipe()) }
            launch { sheetAlpha.animateTo(0f, animations.confirmSwipe()) }
            offset.animateTo(offset.value - with(density) { gesture.confirmOffset.toPx() }, animations.confirmSwipe())
            onOpen()
        }
    }

    LaunchedEffect(closeSignal) { if (closeSignal > 0) close() }
    LaunchedEffect(openSignal) { if (openSignal > 0) confirmOpen() }
    LaunchedEffect(resetKey) {
        if (resetKey > 0) {
            busy = false
            launch { sheetAlpha.snapTo(1f) }
            launch { scrimFactor.snapTo(1f) }
            launch { shrink.snapTo(0f) }
            offset.animateTo(0f, animations.cancelDrag())
        }
    }

    val dragState = rememberDraggableState { delta ->
        if (!busy) scope.launch { offset.snapTo((offset.value + delta).coerceAtMost(0f)) }
    }

    Box(contentAlignment = Alignment.BottomCenter, modifier = modifier.fillMaxSize()) {
        // Scrim como irmão da folha (não pai): o botão acessível "Fechar o painel" não engole o
        // conteúdo da folha na árvore de semântica.
        Box(
            Modifier
                .fillMaxSize()
                .background(colors.scrim.copy(alpha = PanelGesturePolicy.scrimAlpha(progress) * scrimFactor.value))
                .semantics { testTag = LumePanelTags.SCRIM }
                .clickable(
                    interactionSource = remember { MutableInteractionSource() },
                    indication = null,
                    onClickLabel = closeLabel,
                    role = Role.Button,
                    onClick = ::close,
                ),
        )
        Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.BottomCenter) {
            val confirmScale = gesture.confirmScale
            val scale = PanelGesturePolicy.scale(progress) * (1f - (1f - confirmScale) * shrink.value)
            Surface(
                shape = AppTheme.shapes.sheet,
                color = colors.background,
                contentColor = colors.onBackground,
                modifier = Modifier
                    .widthIn(max = AppTheme.sizes.panelSheetMaxWidth)
                    .fillMaxWidth()
                    .graphicsLayer {
                        translationY = offset.value
                        scaleX = scale
                        scaleY = scale
                        alpha = sheetAlpha.value
                    }
                    .shadow(AppTheme.spacing.xl, AppTheme.shapes.sheet, ambientColor = colors.scrim, spotColor = colors.scrim)
                    // Toques dentro da folha não fecham; sem semântica própria (P2-10).
                    .pointerInput(Unit) { detectTapGestures { } }
                    .semantics { testTag = LumePanelTags.SHEET },
            ) {
                Column(
                    Modifier
                        .navigationBarsPadding()
                        .padding(start = AppTheme.spacing.md, end = AppTheme.spacing.md, bottom = AppTheme.spacing.sm),
                ) {
                    // Área de arraste: handle (alvo 48 dp) + cabeçalho.
                    Column(
                        Modifier
                            .fillMaxWidth()
                            .draggable(
                                state = dragState,
                                orientation = Orientation.Vertical,
                                enabled = !busy,
                                onDragStopped = { velocity ->
                                    val upDp = pxToDp(-offset.value)
                                    val velocityUp = pxToDp(-velocity)
                                    if (PanelGesturePolicy.shouldOpen(upDp, velocityUp)) {
                                        confirmOpen()
                                    } else {
                                        offset.animateTo(0f, animations.cancelDrag())
                                    }
                                },
                            )
                            .semantics {
                                testTag = LumePanelTags.DRAG_HANDLE
                                // Sem botões (issue #94): abrir e fechar também como ações do TalkBack.
                                customActions = listOf(
                                    CustomAccessibilityAction(openLabel) { confirmOpen(); true },
                                    CustomAccessibilityAction(closeLabel) { close(); true },
                                )
                            },
                    ) {
                        Box(Modifier.fillMaxWidth().height(AppTheme.sizes.touchTarget - AppTheme.spacing.md), contentAlignment = Alignment.Center) {
                            Box(
                                Modifier
                                    .size(AppTheme.sizes.handleWidth, AppTheme.sizes.handleHeight)
                                    .background(colors.outlineStrong, AppTheme.shapes.pill),
                            )
                        }
                        header()
                    }
                    Spacer(Modifier.height(AppTheme.spacing.sm))
                    content()
                    Spacer(Modifier.height(AppTheme.spacing.sm))
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.Center,
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Icon(LumeIcons.ArrowUp, contentDescription = null, tint = colors.muted, modifier = Modifier.size(AppTheme.sizes.iconTiny))
                        Spacer(Modifier.width(AppTheme.spacing.xxs))
                        Text(
                            if (PanelGesturePolicy.shouldOpen(dragUpDp, 0f)) releaseHint else dragHint,
                            style = AppTheme.typography.bodySmall,
                            color = colors.muted,
                        )
                    }
                    Spacer(Modifier.height(AppTheme.spacing.xs))
                    actions()
                }
            }
        }
    }
}

/** Entrada do app vindo do painel: fade 200 ms (atraso 40 ms) + slide de 24 dp em 240 ms. */
@Composable
fun LumeAppEnter(enabled: Boolean, content: @Composable () -> Unit) {
    val animations = AppTheme.animations
    val offsetPx = with(LocalDensity.current) { AppTheme.gesture.appEnterOffset.toPx() }
    val alpha = remember { Animatable(if (enabled) 0f else 1f) }
    val slide = remember { Animatable(if (enabled) 1f else 0f) }
    LaunchedEffect(enabled) {
        if (enabled) {
            launch { alpha.animateTo(1f, animations.appEnterFade()) }
            slide.animateTo(0f, animations.appEnterSlide())
        }
    }
    Box(
        Modifier.graphicsLayer {
            this.alpha = alpha.value
            translationY = slide.value * offsetPx
        },
    ) { content() }
}
