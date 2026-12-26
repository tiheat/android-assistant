package com.tiago.androidassistant.ui.designsystem

import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.InfiniteTransition
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.StartOffset
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.keyframes
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.State
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.vector.rememberVectorPainter
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

/** Estado visual do orbe/carinha (design-system.md, seção 4). */
enum class LumeOrbPhase {
    IDLE, DOWNLOAD, LISTEN, CAPTURE, TRANSCRIBE, THINK, SPEAK, ERROR, DENIED;

    /** Fases com movimento sutil; as passivas ficam estáticas. */
    val isActive: Boolean get() = this == LISTEN || this == CAPTURE || this == TRANSCRIBE || this == THINK || this == SPEAK

    /**
     * Orelhas por padrão da fase (catálogo do DS). No app quem decide é a disponibilidade do
     * assistente (`AssistantPresentation.ears`, ADR 0031), passada em `LumeOrb(ears = …)`: ela
     * também liga as orelhas na fala de uma resposta já completa (SPEAK com a escuta liberada).
     */
    val hasEars: Boolean get() = this == LISTEN || this == CAPTURE
}

/** Família de cor semântica dos componentes (selos, avisos, ícones). Não se aplica ao Lume: ele tem cor única. */
enum class LumeTone { NEUTRAL, PRIMARY, SUCCESS, SECONDARY, TERTIARY, WARNING, ERROR }

/**
 * Gradiente do corpo do Lume. A cor é única por tema/modo e NÃO depende da [phase] (ADR 0009):
 * o estado aparece só em expressão, movimento, texto e selo.
 */
@Suppress("UNUSED_PARAMETER")
internal fun LumeOrbColors.gradient(phase: LumeOrbPhase): Pair<Color, Color> = lumeA to lumeB

/** Valores de animação da carinha num quadro (0 = repouso). */
private class FaceMotion(
    val blink: State<Float>,
    val ear: State<Float>,
    val bars: List<State<Float>>,
    val dots: List<State<Float>>,
) {
    val barsAnimating: Boolean get() = bars.any { it !== Static }
}

private val Static = mutableFloatStateOf(0f)

/** Alturas base das 5 barras da boca (fallback estático em "onda"), em unidades da face. */
private val BarBase = floatArrayOf(6f, 9.5f, 7f, 10f, 5.5f)

/**
 * Movimento ambiente do orbe (opção A, issue #82): fases 0..1 (voltas completas, lineares) de cada
 * elemento; o desenho converte em pulso/onda. [on] falso = estático (tudo 0, desenho idêntico ao original).
 */
private class OrbAmbient(
    val on: Boolean,
    val breath: State<Float>,
    val outer: State<Float>,
    val inner: State<Float>,
    val arc: State<Float>,
    val wave2: State<Float>,
    val wave3: State<Float>,
    val spin: State<Float>,
)

private val OrbAmbientStatic = OrbAmbient(false, Static, Static, Static, Static, Static, Static, Static)

@Composable
private fun rememberOrbAmbient(animate: Boolean): OrbAmbient {
    if (!animate) return OrbAmbientStatic
    val motion = AppTheme.motion
    val transition = rememberInfiniteTransition(label = "lume-orb-ambient")
    @Composable fun lap(periodMs: Int, label: String) = transition.animateFloat(
        initialValue = 0f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(tween(kotlin.math.abs(periodMs), easing = LinearEasing), RepeatMode.Restart),
        label = label,
    )
    return OrbAmbient(
        on = true,
        breath = lap(motion.orbBreathMs, "orb-breath"),
        outer = lap(motion.ringOuterMs, "ring-outer"),
        inner = lap(motion.ringInnerMs, "ring-inner"),
        arc = lap(motion.ringArcMs, "ring-arc"),
        wave2 = lap(motion.bodyWave2Ms, "body-wave2"),
        wave3 = lap(motion.bodyWave3Ms, "body-wave3"),
        spin = lap(motion.bodySpinMs, "body-spin"),
    )
}

private const val TwoPi = (2.0 * Math.PI).toFloat()

/** Pulso suave 0..1..0 numa volta completa da fase [p] (com defasagem [offset], em fração de ciclo). */
private fun pulse(p: Float, offset: Float = 0f): Float = 0.5f - 0.5f * kotlin.math.cos(TwoPi * (p + offset))

/** Contorno do blob original amostrado (40 pontos por arco) em coordenadas -0,5..0,5, com harmônicos pré-calculados. */
private object BodyOutline {
    const val N = 160
    val x = FloatArray(N)
    val y = FloatArray(N)
    val cos2 = FloatArray(N)
    val sin2 = FloatArray(N)
    val cos3 = FloatArray(N)
    val sin3 = FloatArray(N)

    init {
        var i = 0
        fun quarter(cx: Float, cy: Float, rx: Float, ry: Float, startDeg: Float) {
            for (n in 0 until 40) {
                val ang = Math.toRadians((startDeg + 90f * n / 40f).toDouble())
                x[i] = cx + rx * Math.cos(ang).toFloat() - 0.5f
                y[i] = cy + ry * Math.sin(ang).toFloat() - 0.5f
                i++
            }
        }
        quarter(0.44f, 0.52f, 0.44f, 0.52f, 180f)
        quarter(0.44f, 0.44f, 0.56f, 0.44f, 270f)
        quarter(0.48f, 0.44f, 0.52f, 0.56f, 0f)
        quarter(0.48f, 0.52f, 0.48f, 0.48f, 90f)
        for (k in 0 until N) {
            val th = Math.atan2(y[k].toDouble(), x[k].toDouble())
            cos2[k] = Math.cos(2 * th).toFloat()
            sin2[k] = Math.sin(2 * th).toFloat()
            cos3[k] = Math.cos(3 * th).toFloat()
            sin3[k] = Math.sin(3 * th).toFloat()
        }
    }
}

@Composable
private fun rememberFaceMotion(phase: LumeOrbPhase, animate: Boolean, ears: Boolean): FaceMotion {
    if (!animate || !phase.isActive) return remember { FaceMotion(Static, Static, List(5) { Static }, List(3) { Static }) }
    val motion = AppTheme.motion
    val transition = rememberInfiniteTransition(label = "lume-face")
    return when (phase) {
        LumeOrbPhase.LISTEN -> FaceMotion(
            blink = transition.blink(motion.blinkMs, motion.blinkEventMs),
            ear = transition.earTwitch(motion.blinkMs),
            bars = List(5) { Static },
            dots = List(3) { Static },
        )
        LumeOrbPhase.CAPTURE, LumeOrbPhase.SPEAK -> {
            val period = if (phase == LumeOrbPhase.CAPTURE) motion.mouthCaptureMs else motion.mouthSpeakMs
            FaceMotion(
                blink = if (phase == LumeOrbPhase.CAPTURE) transition.blink(motion.blinkMs, motion.blinkEventMs) else Static,
                ear = when {
                    phase == LumeOrbPhase.CAPTURE -> transition.earTwitch(motion.earCaptureMs)
                    ears -> transition.earTwitch(motion.blinkMs) // falando e já ouvindo
                    else -> Static
                },
                bars = List(5) { i ->
                    transition.animateFloat(
                        initialValue = 0f,
                        targetValue = 1f,
                        animationSpec = infiniteRepeatable(
                            tween(period, easing = FastOutSlowInEasing),
                            RepeatMode.Reverse,
                            StartOffset(i * motion.mouthStaggerMs),
                        ),
                        label = "bar$i",
                    )
                },
                dots = List(3) { Static },
            )
        }
        else -> FaceMotion(
            blink = Static,
            ear = Static,
            bars = List(5) { Static },
            dots = List(3) { i ->
                transition.animateFloat(
                    initialValue = 0f,
                    targetValue = 0f,
                    animationSpec = infiniteRepeatable(
                        keyframes {
                            durationMillis = motion.thoughtMs
                            0f at 0 using FastOutSlowInEasing
                            1f at motion.thoughtMs * 30 / 100 using FastOutSlowInEasing
                            0f at motion.thoughtMs * 60 / 100
                        },
                        RepeatMode.Restart,
                        StartOffset(i * motion.thoughtStaggerMs),
                    ),
                    label = "dot$i",
                )
            },
        )
    }
}

@Composable
private fun InfiniteTransition.blink(periodMs: Int, eventMs: Int): State<Float> = animateFloat(
    initialValue = 0f,
    targetValue = 0f,
    animationSpec = infiniteRepeatable(
        keyframes {
            durationMillis = periodMs
            0f at periodMs / 2
            1f at periodMs / 2 + eventMs / 2 using LinearEasing
            0f at periodMs / 2 + eventMs
        },
    ),
    label = "blink",
)

@Composable
private fun InfiniteTransition.earTwitch(periodMs: Int): State<Float> = animateFloat(
    initialValue = 0f,
    targetValue = 0f,
    animationSpec = infiniteRepeatable(
        keyframes {
            durationMillis = periodMs
            0f at periodMs / 2 - 200
            1f at periodMs / 2 using FastOutSlowInEasing
            -0.6f at periodMs / 2 + 220 using FastOutSlowInEasing
            0f at periodMs / 2 + 480 using FastOutSlowInEasing
        },
    ),
    label = "ear",
)

/**
 * Orbe do Lume com a carinha sempre presente. [ringed] desenha os dois anéis (hero,
 * compacto); sem anéis o blob ocupa quase todo o [size] (painel, avatar). [progress] (0..1)
 * desenha o anel de download real. [animate] liga os loops sutis das fases ativas e o movimento ambiente (opção A, issue #82): respiração do corpo/halo, dois anéis, arco de brilho e ondas/giro do corpo. [ears]: orelhas
 * visíveis = o Lume está disponível para ouvir ou receber mensagem (ADR 0031); padrão da fase.
 */
@Composable
fun LumeOrb(
    phase: LumeOrbPhase,
    size: Dp,
    modifier: Modifier = Modifier,
    progress: Float? = null,
    ringed: Boolean = true,
    showFace: Boolean = true,
    animate: Boolean = rememberAmbientMotionEnabled(),
    contentDescription: String? = null,
    ears: Boolean = phase.hasEars,
) {
    val colors = AppTheme.colors
    val (a, b) = colors.orb.gradient(phase)
    val motion = rememberFaceMotion(phase, animate, ears)
    val ambient = rememberOrbAmbient(animate && phase != LumeOrbPhase.DOWNLOAD)
    val m = AppTheme.motion
    val bodyPath = remember { Path() }
    val arcBrush = remember(b, m) {
        // Sweep de 0 a ringArcSpanDeg: sobe até o pico no meio (perfil senoidal) e volta a 0; o resto é transparente.
        val f = m.ringArcSpanDeg / 360f
        Brush.sweepGradient(
            0f to b.copy(alpha = 0f),
            f * 0.25f to b.copy(alpha = m.ringArcPeakAlpha * 0.7071f),
            f * 0.5f to b.copy(alpha = m.ringArcPeakAlpha),
            f * 0.75f to b.copy(alpha = m.ringArcPeakAlpha * 0.7071f),
            f to b.copy(alpha = 0f),
            1f to b.copy(alpha = 0f),
            center = Offset.Zero,
        )
    }
    val badgeIcon = when (phase) {
        LumeOrbPhase.ERROR -> rememberVectorPainter(LumeIcons.Warning)
        LumeOrbPhase.DENIED -> rememberVectorPainter(LumeIcons.MicOff)
        else -> null
    }
    val semantics = if (contentDescription != null) Modifier.semantics { this.contentDescription = contentDescription } else Modifier
    Canvas(modifier = modifier.size(size).then(semantics)) {
        val blob = when {
            ringed -> this.size.minDimension * 0.726f
            progress != null -> this.size.minDimension * 0.78f
            ears -> this.size.minDimension * 0.84f
            else -> this.size.minDimension * 0.94f
        }
        val c = Offset(this.size.width / 2, this.size.height / 2 + if (!ringed && ears) blob * 0.05f else 0f)
        // Face proporcional ao blob; nos orbes pequenos (painel 48 dp) fica relativamente maior.
        val u = if (blob < 80.dp.toPx()) blob / 78f else blob / 122f
        val thin = 1.dp.toPx()

        // Movimento ambiente (opção A): fases lidas aqui, na fase de desenho; estático = tudo 0.
        val on = ambient.on
        val breath = if (on) pulse(ambient.breath.value) else 0f
        val bodyScale = 1f + m.orbBreathScale * breath
        // Brilho difuso por baixo (o halo respira junto: um pouco mais forte e largo na inspiração).
        val haloR = blob * 0.72f * (1f + m.orbHaloGrow * breath)
        drawCircle(
            brush = Brush.radialGradient(listOf(b.copy(alpha = 0.30f + m.orbHaloAlphaBoost * breath), b.copy(alpha = 0f)), center = c + Offset(0f, blob * 0.12f), radius = haloR),
            radius = haloR,
            center = c + Offset(0f, blob * 0.12f),
        )
        if (ringed) {
            // Interno: alpha sobe e raio cresce, defasado meio ciclo; externo: alpha sobe e raio encolhe.
            val pi = if (on) pulse(ambient.inner.value, m.ringInnerPhase) else 0f
            val po = if (on) pulse(ambient.outer.value) else 0f
            drawCircle(
                b.copy(alpha = m.ringInnerAlphaMin + (m.ringInnerAlphaMax - m.ringInnerAlphaMin) * pi),
                radius = (blob / 2 + blob * 0.1f) * (1f + m.ringInnerRadiusGrow * pi),
                center = c,
                style = Stroke(1.5f * thin),
            )
            val outerR = (this.size.minDimension / 2 - thin) * (1f - m.ringOuterRadiusShrink * po)
            drawCircle(
                b.copy(alpha = m.ringOuterAlphaMin + (m.ringOuterAlphaMax - m.ringOuterAlphaMin) * po),
                radius = outerR,
                center = c,
                style = Stroke(thin),
            )
            if (on) {
                // Arco de brilho girando no anel externo (sweepGradient com centro na origem, transladado e rotacionado).
                translate(c.x, c.y) {
                    rotate(degrees = 360f * ambient.arc.value, pivot = Offset.Zero) {
                        drawArc(
                            brush = arcBrush,
                            startAngle = 0f,
                            sweepAngle = m.ringArcSpanDeg,
                            useCenter = false,
                            topLeft = Offset(-outerR, -outerR),
                            size = Size(outerR * 2, outerR * 2),
                            style = Stroke(m.ringArcStroke.toPx(), cap = StrokeCap.Round),
                        )
                    }
                }
            }
        }
        if (progress != null) {
            val r = if (ringed) blob / 2 + blob * 0.1f else this.size.minDimension / 2 - 3 * thin
            drawArc(
                color = b,
                startAngle = -90f,
                sweepAngle = 360f * progress.coerceIn(0f, 1f),
                useCenter = false,
                topLeft = Offset(c.x - r, c.y - r),
                size = Size(r * 2, r * 2),
                style = Stroke(4f * u.coerceAtLeast(0.6f) * thin, cap = StrokeCap.Round),
            )
        }
        scale(bodyScale, bodyScale, pivot = c) {
        if (ears) {
            val tilt = motion.ear.value * 8f
            for (side in listOf(-1f, 1f)) {
                val ear = c + Offset(side * blob * 0.34f, -blob * 0.42f)
                rotate(degrees = side * tilt, pivot = c) {
                    drawCircle(
                        brush = Brush.radialGradient(listOf(a, b), center = ear + Offset(-blob * 0.03f, -blob * 0.04f), radius = blob * 0.16f),
                        radius = blob * 0.105f,
                        center = ear,
                    )
                }
            }
        }
        val topLeft = Offset(c.x - blob / 2, c.y - blob / 2)
        val bodyShape = if (on) {
            // Ondas viajando no contorno (2 e 3 lobos) + giro lento da forma; só o corpo, a carinha não gira.
            val x2 = TwoPi * ambient.wave2.value * (if (m.bodyWave2Ms < 0) -1f else 1f) - m.bodyWave2Phase
            val x3 = TwoPi * ambient.wave3.value * (if (m.bodyWave3Ms < 0) -1f else 1f) - m.bodyWave3Phase
            val c2 = kotlin.math.cos(x2); val s2 = kotlin.math.sin(x2)
            val c3 = kotlin.math.cos(x3); val s3 = kotlin.math.sin(x3)
            val spin = TwoPi * ambient.spin.value
            val cr = kotlin.math.cos(spin); val sr = kotlin.math.sin(spin)
            bodyPath.rewind()
            for (k in 0 until BodyOutline.N) {
                val d = m.bodyWave2Amp * (BodyOutline.cos2[k] * c2 + BodyOutline.sin2[k] * s2) +
                    m.bodyWave3Amp * (BodyOutline.cos3[k] * c3 + BodyOutline.sin3[k] * s3)
                val px = BodyOutline.x[k] * (1f + d)
                val py = BodyOutline.y[k] * (1f + d)
                val rx = c.x + (px * cr - py * sr) * blob
                val ry = c.y + (px * sr + py * cr) * blob
                if (k == 0) bodyPath.moveTo(rx, ry) else bodyPath.lineTo(rx, ry)
            }
            bodyPath.close()
            bodyPath
        } else {
            blobPath(Rect(topLeft, Size(blob, blob)))
        }
        drawPath(
            path = bodyShape,
            brush = Brush.radialGradient(
                colors = listOf(a.lighten(), a, b),
                center = topLeft + Offset(blob * 0.32f, blob * 0.26f),
                radius = blob * 0.95f,
            ),
        )
        if (showFace) drawFace(phase, c, u, colors.orb.face, motion)
        }
        if (badgeIcon != null) {
            val r = blob * 0.17f
            val bc = c + Offset(blob * 0.40f, blob * 0.36f)
            drawCircle(colors.surface, radius = r, center = bc)
            drawCircle(b, radius = r, center = bc, style = Stroke(thin))
            val iconSize = r * 1.15f
            translate(bc.x - iconSize / 2, bc.y - iconSize / 2) {
                with(badgeIcon) { draw(Size(iconSize, iconSize), colorFilter = ColorFilter.tint(b)) }
            }
        }
    }
}

private fun Color.lighten(): Color = Color(
    red = red + (1f - red) * 0.45f,
    green = green + (1f - green) * 0.45f,
    blue = blue + (1f - blue) * 0.45f,
    alpha = alpha,
)

/** Blob orgânico fixo: border-radius 44% 56% 52% 48% / 52% 44% 56% 48%. */
private fun blobPath(r: Rect): Path = Path().apply {
    val w = r.width
    val h = r.height
    fun oval(cx: Float, cy: Float, rx: Float, ry: Float) = Rect(r.left + cx - rx, r.top + cy - ry, r.left + cx + rx, r.top + cy + ry)
    moveTo(r.left, r.top + 0.52f * h)
    arcTo(oval(0.44f * w, 0.52f * h, 0.44f * w, 0.52f * h), 180f, 90f, false)
    arcTo(oval(0.44f * w, 0.44f * h, 0.56f * w, 0.44f * h), 270f, 90f, false)
    arcTo(oval(0.48f * w, 0.44f * h, 0.52f * w, 0.56f * h), 0f, 90f, false)
    arcTo(oval(0.48f * w, 0.52f * h, 0.48f * w, 0.48f * h), 90f, 90f, false)
    close()
}

private fun DrawScope.drawFace(phase: LumeOrbPhase, c: Offset, u: Float, ink: Color, motion: FaceMotion) {
    val fy = c.y - 4f * u
    val stroke = 2.6f * u
    val eyeDx = 12f * u
    val lookUp = phase == LumeOrbPhase.TRANSCRIBE || phase == LumeOrbPhase.THINK
    val eyeY = if (lookUp) fy - 2f * u else fy

    fun line(from: Offset, to: Offset, width: Float = stroke) = drawLine(ink, from, to, strokeWidth = width, cap = StrokeCap.Round)
    fun arc(cx: Float, top: Float, w: Float, h: Float, start: Float, sweep: Float) = drawArc(
        color = ink,
        startAngle = start,
        sweepAngle = sweep,
        useCenter = false,
        topLeft = Offset(cx - w / 2, top),
        size = Size(w, h),
        style = Stroke(stroke, cap = StrokeCap.Round),
    )

    // Olhos.
    when (phase) {
        LumeOrbPhase.IDLE, LumeOrbPhase.DOWNLOAD -> for (s in listOf(-1f, 1f)) {
            line(Offset(c.x + s * eyeDx - 5.5f * u, eyeY), Offset(c.x + s * eyeDx + 5.5f * u, eyeY))
        }
        else -> {
            val radius = (if (phase == LumeOrbPhase.CAPTURE) 5f else 4.4f) * u
            val squash = 1f - 0.85f * motion.blink.value
            for (s in listOf(-1f, 1f)) {
                val center = Offset(c.x + s * eyeDx, eyeY)
                drawOval(ink, topLeft = Offset(center.x - radius, center.y - radius * squash), size = Size(radius * 2, radius * 2 * squash))
            }
        }
    }

    // Sobrancelhas tristes no erro.
    if (phase == LumeOrbPhase.ERROR) {
        line(Offset(c.x - 17f * u, eyeY - 8f * u), Offset(c.x - 7f * u, eyeY - 11f * u))
        line(Offset(c.x + 7f * u, eyeY - 11f * u), Offset(c.x + 17f * u, eyeY - 8f * u))
    }

    // Pontinhos de pensamento.
    if (lookUp) {
        for (i in 0..2) {
            val rise = motion.dots[i].value * 3f * u
            drawCircle(ink.copy(alpha = ink.alpha * 0.85f), radius = 1.9f * u, center = Offset(c.x + (i - 1) * 7f * u, eyeY - 15f * u - rise))
        }
    }

    // Boca.
    val mouthY = fy + 9f * u
    when (phase) {
        LumeOrbPhase.CAPTURE, LumeOrbPhase.SPEAK -> for (i in 0..4) {
            val animated = motion.bars[i].value
            val h = if (!motion.barsAnimating) BarBase[i] * u else (4f + 7f * animated) * u
            val x = c.x + (i - 2) * 6f * u
            line(Offset(x, mouthY + 3f * u - h / 2), Offset(x, mouthY + 3f * u + h / 2), 2.8f * u)
        }
        LumeOrbPhase.ERROR -> arc(c.x, mouthY + 2f * u, 16f * u, 11f * u, 200f, 140f)
        LumeOrbPhase.DENIED -> line(Offset(c.x - 6f * u, mouthY + 4f * u), Offset(c.x + 6f * u, mouthY + 4f * u))
        LumeOrbPhase.TRANSCRIBE, LumeOrbPhase.THINK -> arc(c.x, mouthY - 4f * u, 10f * u, 9f * u, 20f, 140f)
        else -> arc(c.x, mouthY - 5f * u, 14f * u, 12f * u, 20f, 140f)
    }
}
