package com.tiago.androidassistant.ui.designsystem

import androidx.compose.runtime.Immutable
import androidx.compose.ui.text.ExperimentalTextApi
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontVariation
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import com.tiago.androidassistant.R

/**
 * Nunito (variável, SIL OFL 1.1 — licença em `assets/licenses/OFL-1.1-Nunito.txt`) empacotada em
 * `res/font/nunito.ttf`, com um peso por instância da fonte variável. Se a fonte não carregar,
 * o Compose cai na fonte padrão do sistema.
 */
@OptIn(ExperimentalTextApi::class)
private fun nunito(weight: Int) = Font(
    resId = R.font.nunito,
    weight = FontWeight(weight),
    variationSettings = FontVariation.Settings(FontVariation.weight(weight)),
)

val LumeFontFamily: FontFamily = FontFamily(
    nunito(500),
    nunito(600),
    nunito(700),
    nunito(800),
)

private fun style(size: Float, line: Float, weight: Int, tracking: Float = 0f) = TextStyle(
    fontFamily = LumeFontFamily,
    fontWeight = FontWeight(weight),
    fontSize = size.sp,
    lineHeight = line.sp,
    letterSpacing = tracking.em,
)

/** Escala tipográfica do Lume (design-system.md, seção 5). */
@Immutable
data class LumeTypography(
    val displayLarge: TextStyle = style(32f, 38f, 800, -0.02f),
    val headlineLarge: TextStyle = style(26f, 31f, 800, -0.02f),
    val headlineMedium: TextStyle = style(23f, 28f, 800, -0.02f),
    val titleLarge: TextStyle = style(20f, 26f, 800, -0.01f),
    val titleMedium: TextStyle = style(15f, 20f, 800, -0.01f),
    val titleSmall: TextStyle = style(13.5f, 18f, 800, -0.01f),
    val bodyLarge: TextStyle = style(14.5f, 21.5f, 600),
    val bodyMedium: TextStyle = style(13.5f, 20f, 500),
    val bodySmall: TextStyle = style(12f, 18f, 500),
    val labelLarge: TextStyle = style(14f, 18f, 800),
    val labelMedium: TextStyle = style(12.5f, 16f, 800),
    /** Caixa alta: "VOCÊ", "LUME", títulos de seção. */
    val labelSmall: TextStyle = style(11f, 15f, 800, 0.06f),
    /** Caixa alta: kicker de seção. */
    val overline: TextStyle = style(10.5f, 14f, 800, 0.1f),
    /** Destaque em texto corrido (ex.: "Iniciar escuta" no subtítulo). */
    val emphasis: TextStyle = style(13.5f, 20f, 800),
)

/** Mapeia para o Typography do Material 3 (componentes M3 herdam a fonte do Lume). */
internal fun LumeTypography.toMaterial3() = androidx.compose.material3.Typography(
    displayLarge = displayLarge,
    headlineLarge = headlineLarge,
    headlineMedium = headlineMedium,
    titleLarge = titleLarge,
    titleMedium = titleMedium,
    titleSmall = titleSmall,
    bodyLarge = bodyLarge,
    bodyMedium = bodyMedium,
    bodySmall = bodySmall,
    labelLarge = labelLarge,
    labelMedium = labelMedium,
    labelSmall = labelSmall,
)
