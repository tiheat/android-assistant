package com.tiago.androidassistant.ui.designsystem

import android.provider.Settings
import androidx.compose.animation.core.FiniteAnimationSpec
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.FastOutLinearInEasing
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.CornerBasedShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.currentStateAsState

/** Formas do Lume (seção 7). */
@Immutable
data class LumeShapes(
    val xs: CornerBasedShape = RoundedCornerShape(10.dp),
    val sm: CornerBasedShape = RoundedCornerShape(14.dp),
    val md: CornerBasedShape = RoundedCornerShape(18.dp),
    val notice: CornerBasedShape = RoundedCornerShape(20.dp),
    val card: CornerBasedShape = RoundedCornerShape(24.dp),
    val cardLarge: CornerBasedShape = RoundedCornerShape(26.dp),
    val composer: CornerBasedShape = RoundedCornerShape(26.dp),
    /** Folha do painel: só os cantos de cima. */
    val sheet: CornerBasedShape = RoundedCornerShape(topStart = 36.dp, topEnd = 36.dp),
    val sheetFloating: CornerBasedShape = RoundedCornerShape(36.dp),
    val pill: CornerBasedShape = RoundedCornerShape(percent = 50),
    val circle: CornerBasedShape = CircleShape,
    /** Bolha do usuário: 24/24/8/24 (canto inferior direito menor). */
    val bubbleUser: CornerBasedShape = RoundedCornerShape(topStart = 24.dp, topEnd = 24.dp, bottomEnd = 8.dp, bottomStart = 24.dp),
    /** Bolha do assistente: 24/24/24/8 (canto inferior esquerdo menor). */
    val bubbleAssistant: CornerBasedShape = RoundedCornerShape(topStart = 24.dp, topEnd = 24.dp, bottomEnd = 24.dp, bottomStart = 8.dp),
)

/** Easing "emphasized decelerate" do Material 3. */
val EmphasizedDecelerateEasing = CubicBezierEasing(0.05f, 0.7f, 0.1f, 1f)

/** Specs de animação prontas, derivadas de [LumeMotion]. Telas usam só estas. */
@Immutable
class LumeAnimations(private val motion: LumeMotion, val reduced: Boolean) {
    private fun ms(value: Int) = if (reduced) minOf(value, motion.reducedMs) else value

    fun <T> press(): FiniteAnimationSpec<T> = tween(ms(motion.pressMs))
    fun <T> closeSheet(): FiniteAnimationSpec<T> = tween(ms(motion.closeSheetMs), easing = FastOutLinearInEasing)
    fun <T> scrimOut(): FiniteAnimationSpec<T> = tween(ms(motion.scrimOutMs), easing = FastOutLinearInEasing)
    fun <T> cancelDrag(): FiniteAnimationSpec<T> =
        if (reduced) tween(motion.reducedMs) else spring(Spring.DampingRatioNoBouncy, Spring.StiffnessMediumLow)
    fun <T> confirmSwipe(): FiniteAnimationSpec<T> = tween(ms(motion.confirmSwipeMs), easing = EmphasizedDecelerateEasing)
    fun <T> appEnterFade(): FiniteAnimationSpec<T> =
        tween(ms(motion.appFadeMs), delayMillis = if (reduced) 0 else motion.appFadeDelayMs)
    fun <T> appEnterSlide(): FiniteAnimationSpec<T> = tween(ms(motion.openAppMs), easing = EmphasizedDecelerateEasing)
    fun <T> content(): FiniteAnimationSpec<T> = tween(ms(motion.themeMs), easing = FastOutSlowInEasing)
}

internal val LocalLumeColors = staticCompositionLocalOf { LumeThemeCatalog.theme(LumeThemeId.Default, false) }
internal val LocalLumeTypography = staticCompositionLocalOf { LumeTypography() }
internal val LocalLumeSpacing = staticCompositionLocalOf { LumeSpacing() }
internal val LocalLumeRadii = staticCompositionLocalOf { LumeRadii() }
internal val LocalLumeSizes = staticCompositionLocalOf { LumeSizes() }
internal val LocalLumeShapes = staticCompositionLocalOf { LumeShapes() }
internal val LocalLumeMotion = staticCompositionLocalOf { LumeMotion() }
internal val LocalLumeGesture = staticCompositionLocalOf { LumePanelGesture() }
internal val LocalLumeAnimations = staticCompositionLocalOf { LumeAnimations(LumeMotion(), reduced = false) }
internal val LocalLumeIsDark = staticCompositionLocalOf { false }
internal val LocalLumeThemeId = staticCompositionLocalOf { LumeThemeId.Default }

/** Ponto único de acesso aos tokens para as telas (equivalente ao `MaterialTheme.*`). */
object AppTheme {
    val colors: LumeColors
        @Composable @ReadOnlyComposable get() = LocalLumeColors.current
    val typography: LumeTypography
        @Composable @ReadOnlyComposable get() = LocalLumeTypography.current
    val spacing: LumeSpacing
        @Composable @ReadOnlyComposable get() = LocalLumeSpacing.current
    val radii: LumeRadii
        @Composable @ReadOnlyComposable get() = LocalLumeRadii.current
    val sizes: LumeSizes
        @Composable @ReadOnlyComposable get() = LocalLumeSizes.current
    val shapes: LumeShapes
        @Composable @ReadOnlyComposable get() = LocalLumeShapes.current
    val motion: LumeMotion
        @Composable @ReadOnlyComposable get() = LocalLumeMotion.current
    val animations: LumeAnimations
        @Composable @ReadOnlyComposable get() = LocalLumeAnimations.current
    val gesture: LumePanelGesture
        @Composable @ReadOnlyComposable get() = LocalLumeGesture.current
    val isDark: Boolean
        @Composable @ReadOnlyComposable get() = LocalLumeIsDark.current
    val themeId: LumeThemeId
        @Composable @ReadOnlyComposable get() = LocalLumeThemeId.current
}

/** "Remover animações" do Android (escala de animação 0). */
@Composable
fun rememberReducedMotion(): Boolean {
    val context = LocalContext.current
    return remember(context) {
        runCatching {
            Settings.Global.getFloat(context.contentResolver, Settings.Global.ANIMATOR_DURATION_SCALE, 1f) == 0f
        }.getOrDefault(false)
    }
}

/**
 * Animações contínuas da carinha só com a tela em primeiro plano (RESUMED) e sem "remover
 * animações"; fora disso, a expressão estática equivalente.
 */
@Composable
fun rememberAmbientMotionEnabled(): Boolean {
    val reduced = AppTheme.animations.reduced
    val lifecycle by LocalLifecycleOwner.current.lifecycle.currentStateAsState()
    return !reduced && lifecycle.isAtLeast(Lifecycle.State.RESUMED)
}

/**
 * Tema do app. [isDarkOverride] força o modo (previews); senão resolve [appearanceMode] com o
 * claro/escuro do sistema.
 */
@Composable
fun LumeTheme(
    themeId: LumeThemeId = LumeThemeId.Default,
    appearanceMode: AppearanceMode = AppearanceMode.Default,
    isDarkOverride: Boolean? = null,
    reducedMotion: Boolean = rememberReducedMotion(),
    content: @Composable () -> Unit,
) {
    val isDark = isDarkOverride ?: appearanceMode.resolveDark(isSystemInDarkTheme())
    val colors = LumeThemeCatalog.theme(themeId, isDark)
    val typography = remember { LumeTypography() }
    val shapes = remember { LumeShapes() }
    val motion = remember { LumeMotion() }
    val animations = remember(reducedMotion) { LumeAnimations(motion, reducedMotion) }
    CompositionLocalProvider(
        LocalLumeColors provides colors,
        LocalLumeTypography provides typography,
        LocalLumeShapes provides shapes,
        LocalLumeMotion provides motion,
        LocalLumeAnimations provides animations,
        LocalLumeIsDark provides isDark,
        LocalLumeThemeId provides themeId,
    ) {
        MaterialTheme(
            colorScheme = colors.toMaterial3(isDark),
            typography = typography.toMaterial3(),
            shapes = Shapes(small = shapes.sm, medium = shapes.card, large = shapes.sheetFloating),
            content = content,
        )
    }
}

/** ColorScheme M3 derivado dos tokens, para Switch/TextField/ripple ficarem coerentes. */
internal fun LumeColors.toMaterial3(isDark: Boolean): ColorScheme {
    val base = if (isDark) darkColorScheme() else lightColorScheme()
    return base.copy(
        primary = primary,
        onPrimary = onPrimary,
        primaryContainer = primaryContainer,
        onPrimaryContainer = onPrimaryContainer,
        secondary = secondary,
        onSecondary = onPrimary,
        secondaryContainer = secondaryContainer,
        onSecondaryContainer = onSecondaryContainer,
        tertiary = tertiary,
        onTertiary = onPrimary,
        tertiaryContainer = tertiaryContainer,
        onTertiaryContainer = onTertiaryContainer,
        background = background,
        onBackground = onBackground,
        surface = surface,
        onSurface = onBackground,
        surfaceVariant = surfaceContainer,
        onSurfaceVariant = muted,
        surfaceContainer = surfaceContainer,
        surfaceContainerHigh = surfaceRaised,
        surfaceContainerHighest = surfaceRaised,
        surfaceContainerLow = surface,
        surfaceContainerLowest = surface,
        surfaceBright = surfaceRaised,
        surfaceDim = surfaceContainer,
        surfaceTint = primary,
        inverseSurface = onBackground,
        inverseOnSurface = background,
        inversePrimary = primaryContainer,
        outline = outlineStrong,
        outlineVariant = outline,
        error = error,
        onError = onPrimary,
        errorContainer = errorContainer,
        onErrorContainer = onErrorContainer,
        scrim = scrim,
    )
}
