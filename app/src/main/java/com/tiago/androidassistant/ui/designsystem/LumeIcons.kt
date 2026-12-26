package com.tiago.androidassistant.ui.designsystem

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.PathParser
import androidx.compose.ui.unit.dp
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

/**
 * Ícones próprios do Lume (seção 10): linha arredondada, traço 1,9 dp, grade 24×24.
 * Desenhados localmente — o app não usa `material-icons-extended`. A cor vem do `tint`.
 */
object LumeIcons {
    private fun icon(name: String, vararg paths: String, filled: List<String> = emptyList()): ImageVector {
        val builder = ImageVector.Builder(
            name = "Lume.$name",
            defaultWidth = 24.dp,
            defaultHeight = 24.dp,
            viewportWidth = 24f,
            viewportHeight = 24f,
        )
        for (d in paths) {
            builder.addPath(
                pathData = PathParser().parsePathString(d).toNodes(),
                stroke = SolidColor(Color.Black),
                strokeLineWidth = 1.9f,
                strokeLineCap = StrokeCap.Round,
                strokeLineJoin = StrokeJoin.Round,
            )
        }
        for (d in filled) {
            builder.addPath(pathData = PathParser().parsePathString(d).toNodes(), fill = SolidColor(Color.Black))
        }
        return builder.build()
    }

    /** Engrenagem com 8 dentes, gerada em código (contorno + furo central). */
    private fun gearPath(): String {
        val sb = StringBuilder()
        val teeth = 8
        val outer = 9.6
        val inner = 7.4
        val steps = teeth * 4
        for (i in 0 until steps) {
            val r = if (i % 4 == 1 || i % 4 == 2) outer else inner
            val a = 2 * PI * i / steps - PI / 2 + PI / steps
            val x = 12 + r * cos(a)
            val y = 12 + r * sin(a)
            sb.append(if (i == 0) "M" else "L").append("%.2f %.2f ".format(java.util.Locale.US, x, y))
        }
        sb.append("Z")
        return sb.toString()
    }

    private const val CIRCLE_3 = "M15 12a3 3 0 1 1 -6 0a3 3 0 1 1 6 0Z"

    val Settings: ImageVector = icon("settings", gearPath(), CIRCLE_3)
    val Mic: ImageVector = icon(
        "mic",
        "M12 3a3 3 0 0 1 3 3v5a3 3 0 0 1 -6 0V6a3 3 0 0 1 3 -3Z",
        "M5.5 11a6.5 6.5 0 0 0 13 0",
        "M12 17.5V21",
    )
    val MicOff: ImageVector = icon(
        "mic_off",
        "M15 9.5V6a3 3 0 0 0 -5.8 -1.1",
        "M9 9v2a3 3 0 0 0 4.9 2.3",
        "M5.5 11a6.5 6.5 0 0 0 10.4 5.2",
        "M18.4 12.6a6.5 6.5 0 0 0 0.1 -1.6",
        "M12 17.5V21",
        "M4 4l16 16",
    )
    val Send: ImageVector = icon("send", "M4.5 12.5L19.5 5l-4 15l-3.5 -6.5Z", "M12 13.5l7.5 -8.5")
    val ArrowUp: ImageVector = icon("arrow_up", "M12 19V5", "M6 11l6 -6l6 6")
    val Stop: ImageVector = icon("stop", "M8 6h8a2 2 0 0 1 2 2v8a2 2 0 0 1 -2 2H8a2 2 0 0 1 -2 -2V8a2 2 0 0 1 2 -2Z")
    val Close: ImageVector = icon("close", "M6 6l12 12", "M18 6L6 18")
    val Delete: ImageVector = icon(
        "delete",
        "M4.5 7h15",
        "M9.5 7V5a1 1 0 0 1 1 -1h3a1 1 0 0 1 1 1v2",
        "M6.5 7l0.9 12a1.5 1.5 0 0 0 1.5 1.4h6.2a1.5 1.5 0 0 0 1.5 -1.4L17.5 7",
        "M10 11v5.5",
        "M14 11v5.5",
    )
    val ArrowBack: ImageVector = icon("arrow_back", "M15 5l-7 7l7 7")
    val ExpandMore: ImageVector = icon("expand_more", "M6 9l6 6l6 -6")
    val Check: ImageVector = icon("check", "M5 12.5l4.5 4.5L19 7.5")
    val Warning: ImageVector = icon(
        "warning",
        "M10.3 4.2a2 2 0 0 1 3.4 0l7 12.1a2 2 0 0 1 -1.7 3H5a2 2 0 0 1 -1.7 -3Z",
        "M12 9.5v4",
        "M12 16.6v0.1",
    )
    val Sparkle: ImageVector = icon(
        "sparkle",
        "M10 3.5l1.6 4.4l4.4 1.6l-4.4 1.6L10 15.5l-1.6 -4.4L4 9.5l4.4 -1.6Z",
        "M17.5 14.5l0.8 2.2l2.2 0.8l-2.2 0.8l-0.8 2.2l-0.8 -2.2l-2.2 -0.8l2.2 -0.8Z",
    )
    val Headphones: ImageVector = icon(
        "headphones",
        "M4 15v-3a8 8 0 0 1 16 0v3",
        "M4 15h2.5a1.5 1.5 0 0 1 1.5 1.5v2a1.5 1.5 0 0 1 -1.5 1.5H5.5A1.5 1.5 0 0 1 4 18.5Z",
        "M20 15h-2.5a1.5 1.5 0 0 0 -1.5 1.5v2a1.5 1.5 0 0 0 1.5 1.5h1A1.5 1.5 0 0 0 20 18.5Z",
    )
    val Battery: ImageVector = icon(
        "battery",
        "M5 8h12a2 2 0 0 1 2 2v4a2 2 0 0 1 -2 2H5a2 2 0 0 1 -2 -2v-4a2 2 0 0 1 2 -2Z",
        "M21.5 11v2",
        "M6.5 12h4",
    )
    val Lock: ImageVector = icon(
        "lock",
        "M6.5 11h11a1.5 1.5 0 0 1 1.5 1.5v6a1.5 1.5 0 0 1 -1.5 1.5h-11A1.5 1.5 0 0 1 5 18.5v-6A1.5 1.5 0 0 1 6.5 11Z",
        "M8 11V8a4 4 0 0 1 8 0v3",
    )
    val Contrast: ImageVector = icon(
        "contrast",
        "M20.5 12a8.5 8.5 0 1 1 -17 0a8.5 8.5 0 1 1 17 0Z",
        filled = listOf("M12 3.5a8.5 8.5 0 0 1 0 17Z"),
    )
    val Sun: ImageVector = icon(
        "sun",
        "M16 12a4 4 0 1 1 -8 0a4 4 0 1 1 8 0Z",
        "M12 2.5v2", "M12 19.5v2", "M2.5 12h2", "M19.5 12h2",
        "M5.3 5.3l1.4 1.4", "M17.3 17.3l1.4 1.4", "M5.3 18.7l1.4 -1.4", "M17.3 6.7l1.4 -1.4",
    )
    val Moon: ImageVector = icon("moon", "M19.5 14.5A8 8 0 0 1 9.5 4.5a8 8 0 1 0 10 10Z")

    // Configurações em hub + páginas (docs/design/configuracoes.md §9).
    val ChevronRight: ImageVector = icon("chevron_right", "M9 5l7 7l-7 7")
    val Link: ImageVector = icon(
        "link",
        "M10.5 13.5a3.5 3.5 0 0 0 5 0l3 -3a3.5 3.5 0 0 0 -5 -5l-1 1",
        "M13.5 10.5a3.5 3.5 0 0 0 -5 0l-3 3a3.5 3.5 0 0 0 5 5l1 -1",
    )
    val Info: ImageVector = icon("info", "M20.5 12a8.5 8.5 0 1 1 -17 0a8.5 8.5 0 1 1 17 0Z", "M12 11v5.5", "M12 7.6v0.4")
    val Phone: ImageVector = icon(
        "phone",
        "M8 2.5h8a2 2 0 0 1 2 2v15a2 2 0 0 1 -2 2H8a2 2 0 0 1 -2 -2v-15a2 2 0 0 1 2 -2Z",
        "M10.5 18.5h3",
    )
    val Copy: ImageVector = icon(
        "copy",
        "M10 9h8.5a1.5 1.5 0 0 1 1.5 1.5v8.5a1.5 1.5 0 0 1 -1.5 1.5H10a1.5 1.5 0 0 1 -1.5 -1.5v-8.5A1.5 1.5 0 0 1 10 9Z",
        "M15.5 9V5.5A1.5 1.5 0 0 0 14 4H5.5A1.5 1.5 0 0 0 4 5.5V14a1.5 1.5 0 0 0 1.5 1.5H8.5",
    )
    val Search: ImageVector = icon("search", "M17 10.5a6.5 6.5 0 1 1 -13 0a6.5 6.5 0 1 1 13 0Z", "M15.5 15.5l4.5 4.5")

    /** Os 25 ícones do conjunto (19 do Lume v2 + 6 das Configurações), para a galeria/preview e testes. */
    val all: List<ImageVector> = listOf(
        Settings, Mic, MicOff, Send, ArrowUp, Stop, Close, Delete, ArrowBack, ExpandMore,
        Check, Warning, Sparkle, Headphones, Battery, Lock, Contrast, Sun, Moon,
        ChevronRight, Link, Info, Phone, Copy, Search,
    )
}
