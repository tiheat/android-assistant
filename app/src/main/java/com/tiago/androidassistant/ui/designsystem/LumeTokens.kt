package com.tiago.androidassistant.ui.designsystem

import androidx.compose.runtime.Immutable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

/** Temas do Lume v2 (docs/design/lume-v2/design-system.md, seção 3). [key] é o valor salvo em `theme_id`. */
enum class LumeThemeId(val key: String) {
    CREME("creme"),
    MARE("mare"),
    LAVANDA("lavanda"),
    FLORESTA("floresta"),
    ;

    companion object {
        val Default = CREME

        /** Valor salvo desconhecido/ausente cai no padrão (Creme). */
        fun fromKey(key: String?): LumeThemeId = entries.firstOrNull { it.key == key } ?: Default
    }
}

/** Modo de aparência, independente do tema. [key] é o valor salvo em `appearance_mode`. */
enum class AppearanceMode(val key: String) {
    SYSTEM("system"),
    LIGHT("light"),
    DARK("dark"),
    ;

    /** Modo efetivo: [SYSTEM] segue o Android; [LIGHT]/[DARK] fixam. */
    fun resolveDark(isSystemDark: Boolean): Boolean = when (this) {
        SYSTEM -> isSystemDark
        LIGHT -> false
        DARK -> true
    }

    companion object {
        val Default = SYSTEM

        fun fromKey(key: String?): AppearanceMode = entries.firstOrNull { it.key == key } ?: Default
    }
}

/** Preferência de aparência persistida (tema + modo). */
data class AppearanceSettings(
    val themeId: LumeThemeId = LumeThemeId.Default,
    val mode: AppearanceMode = AppearanceMode.Default,
)

@Immutable
data class LumeOrbColors(
    /** Cor única do Lume por tema/modo: igual em TODAS as fases (ADR 0009); o estado nunca troca a cor. */
    val lumeA: Color,
    val lumeB: Color,
    val foreground: Color,
    val face: Color,
)

@Immutable
data class LumeColors(
    val background: Color,
    val surface: Color,
    val surfaceContainer: Color,
    val surfaceRaised: Color,
    val onBackground: Color,
    val muted: Color,
    val outline: Color,
    val outlineStrong: Color,
    val primary: Color,
    val onPrimary: Color,
    val primaryContainer: Color,
    val onPrimaryContainer: Color,
    val secondary: Color,
    val secondaryContainer: Color,
    val onSecondaryContainer: Color,
    val tertiary: Color,
    val tertiaryContainer: Color,
    val onTertiaryContainer: Color,
    val success: Color,
    val successContainer: Color,
    val onSuccessContainer: Color,
    val warning: Color,
    val warningContainer: Color,
    val onWarningContainer: Color,
    val error: Color,
    val errorContainer: Color,
    val onErrorContainer: Color,
    val scrim: Color,
    val glowA: Color,
    val glowB: Color,
    val orb: LumeOrbColors,
) {
    /** Cor transparente (para fundos/bordas "sem cor"), exposta como token. */
    val transparent: Color get() = Color.Transparent
}

object LumeThemeCatalog {
    fun theme(id: LumeThemeId, isDark: Boolean): LumeColors = when (id) {
        LumeThemeId.CREME -> if (isDark) LumePalettes.CremeDark else LumePalettes.CremeLight
        LumeThemeId.MARE -> if (isDark) LumePalettes.MareDark else LumePalettes.MareLight
        LumeThemeId.LAVANDA -> if (isDark) LumePalettes.LavandaDark else LumePalettes.LavandaLight
        LumeThemeId.FLORESTA -> if (isDark) LumePalettes.FlorestaDark else LumePalettes.FlorestaLight
    }
}

/** Espaçamentos (base 4 dp), seção 6. */
@Immutable
data class LumeSpacing(
    val none: Dp = 0.dp,
    val hairline: Dp = 2.dp,
    val xxs: Dp = 4.dp,
    val xs: Dp = 8.dp,
    val sm: Dp = 12.dp,
    val md: Dp = 16.dp,
    val lg: Dp = 20.dp,
    val xl: Dp = 24.dp,
    val xxl: Dp = 32.dp,
    val xxxl: Dp = 40.dp,
    /** Margem lateral da tela principal. */
    val screenH: Dp = 20.dp,
    /** Margem lateral de Configurações. */
    val settingsH: Dp = 18.dp,
    /** Entre cartões. */
    val cardGap: Dp = 10.dp,
    /** Padding interno de cartão. */
    val cardPadding: Dp = 16.dp,
    /** Padding de aviso. */
    val noticePadding: Dp = 12.dp,
    /** Entre título e subtítulo. */
    val titleGap: Dp = 6.dp,
    /** Entre seções. */
    val section: Dp = 22.dp,
)

/** Raios (seção 7). */
@Immutable
data class LumeRadii(
    val xs: Dp = 10.dp,
    val sm: Dp = 14.dp,
    val md: Dp = 18.dp,
    val notice: Dp = 20.dp,
    val lg: Dp = 24.dp,
    val xl: Dp = 26.dp,
    val xxl: Dp = 36.dp,
)

/** Tamanhos de componentes (alvos de toque, orbe, ícones). */
@Immutable
data class LumeSizes(
    val buttonHeight: Dp = 52.dp,
    val buttonCompactHeight: Dp = 48.dp,
    val touchTarget: Dp = 48.dp,
    val iconButton: Dp = 44.dp,
    val icon: Dp = 20.dp,
    val iconSmall: Dp = 18.dp,
    val iconTiny: Dp = 14.dp,
    val iconTile: Dp = 38.dp,
    val composerHeight: Dp = 52.dp,
    val sendButton: Dp = 42.dp,
    val chipHeight: Dp = 32.dp,
    val chipDot: Dp = 7.dp,
    val segmentedHeight: Dp = 42.dp,
    val orbHero: Dp = 168.dp,
    val orbCompact: Dp = 136.dp,
    val orbHeader: Dp = 96.dp,
    val orbPanel: Dp = 48.dp,
    val orbAvatar: Dp = 14.dp,
    val orbPreview: Dp = 40.dp,
    val themeSwatch: Dp = 36.dp,
    val themeDot: Dp = 12.dp,
    val progressHeight: Dp = 8.dp,
    val handleWidth: Dp = 38.dp,
    val handleHeight: Dp = 4.dp,
    val borderThin: Dp = 1.dp,
    val borderSelected: Dp = 1.5.dp,
    val focusRing: Dp = 3.dp,
    val panelMaxMessages: Dp = 300.dp,
    val panelSheetMaxWidth: Dp = 560.dp,
    val divider: Dp = 1.dp,
    /** Abaixo desta altura (celular deitado) a principal põe conversa e controles lado a lado. */
    val compactHeight: Dp = 480.dp,
    /**
     * Altura livre (janela menos teclado e barras) a partir da qual a principal, com o teclado aberto,
     * mantém avisos, "Sempre ouvindo" e os botões principais. Abaixo (celular em retrato, tablet
     * deitado), eles saem até o teclado fechar (issue #83).
     */
    val typingRoomyHeight: Dp = 600.dp,
)

/** Durações (ms) e parâmetros de movimento (seção 9). As specs ficam em [LumeAnimations]. */
@Immutable
data class LumeMotion(
    val pressMs: Int = 120,
    val closeSheetMs: Int = 160,
    val scrimOutMs: Int = 140,
    val cancelDragMs: Int = 180,
    val confirmSwipeMs: Int = 220,
    val openAppMs: Int = 240,
    val appFadeMs: Int = 200,
    val appFadeDelayMs: Int = 40,
    val reducedMs: Int = 100,
    val blinkMs: Int = 4800,
    val blinkEventMs: Int = 80,
    val earCaptureMs: Int = 3400,
    val mouthCaptureMs: Int = 900,
    val mouthSpeakMs: Int = 800,
    val mouthStaggerMs: Int = 150,
    val thoughtMs: Int = 1300,
    val thoughtStaggerMs: Int = 160,
    val themeMs: Int = 220,
    /** Mini ondas do selo ao ouvir: período de uma subida+descida, defasagem entre barras e escala mínima da altura. */
    val chipWaveMs: Int = 900,
    val chipWaveStaggerMs: Int = 150,
    val chipWaveMinScale: Float = 0.45f,
    /** Círculos do fundo: período (ms) de ida e volta de cada brilho (primos entre si, para não sincronizar). */
    val backdropDriftAMs: Int = 22000,
    val backdropDriftBMs: Int = 29000,
    /** Deriva máxima, como fração da maior dimensão da tela. */
    val backdropDriftFraction: Float = 0.06f,
    /** Aumento máximo de escala ("respiração") do brilho. */
    val backdropBreathScale: Float = 0.08f,
    /**
     * Lume (opção A aprovada, issue #82). Períodos em ms de um ciclo completo (sobe e desce); todos os
     * valores são intensidade 1,0. Respiração do corpo/halo: escala do corpo e, no halo, raio e alpha extra.
     */
    val orbBreathMs: Int = 5200,
    val orbBreathScale: Float = 0.03f,
    val orbHaloGrow: Float = 0.16f,
    val orbHaloAlphaBoost: Float = 0.12f,
    /** Anel externo: alpha base→pico, encolhimento máximo do raio e período. */
    val ringOuterMs: Int = 6200,
    val ringOuterAlphaMin: Float = 0.18f,
    val ringOuterAlphaMax: Float = 0.50f,
    val ringOuterRadiusShrink: Float = 0.03f,
    /** Anel interno: alpha base→pico, crescimento máximo do raio, período e defasagem (fração de ciclo). */
    val ringInnerMs: Int = 7400,
    val ringInnerAlphaMin: Float = 0.42f,
    val ringInnerAlphaMax: Float = 0.62f,
    val ringInnerRadiusGrow: Float = 0.03f,
    val ringInnerPhase: Float = 0.5f,
    /** Arco de brilho que gira no anel externo: abertura (graus), período de uma volta, alpha de pico e espessura. */
    val ringArcSpanDeg: Float = 100f,
    val ringArcMs: Int = 16000,
    val ringArcPeakAlpha: Float = 0.62f,
    val ringArcStroke: Dp = 2.2.dp,
    /**
     * Forma orgânica do corpo: ondas viajando no contorno (2 e 3 lobos; amplitude como fração do raio,
     * período em ms — negativo = sentido contrário — e fase em radianos) e giro lento da forma.
     */
    val bodyWave2Amp: Float = 0.022f,
    val bodyWave2Ms: Int = 9000,
    val bodyWave2Phase: Float = 0f,
    val bodyWave3Amp: Float = 0.016f,
    val bodyWave3Ms: Int = -13000,
    val bodyWave3Phase: Float = 1.3f,
    val bodySpinMs: Int = 40000,
)

/** Parâmetros do gesto do painel (spec do painel, "Gestos e animação do swipe up"). */
@Immutable
data class LumePanelGesture(
    val dragRange: Dp = 220.dp,
    val openDistance: Dp = 96.dp,
    /** dp/s. */
    val openVelocity: Float = 600f,
    val closeOffset: Dp = 28.dp,
    val confirmOffset: Dp = 120.dp,
    val minScale: Float = 0.96f,
    val confirmScale: Float = 0.94f,
    val scrimRestAlpha: Float = 0.38f,
    val scrimDragAlpha: Float = 0.24f,
    val appEnterOffset: Dp = 24.dp,
)
