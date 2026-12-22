package com.tiago.androidassistant.designguard

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.nio.file.Files

class DesignSystemGuardrailTest {
    private val screenPath = "app/src/main/java/com/tiago/androidassistant/ui/HomeScreen.kt"
    private val designSystemPath = "app/src/main/java/com/tiago/androidassistant/ui/designsystem/AppTokens.kt"

    @Test
    fun `repositorio passa no guardrail do design system`() {
        val repoRoot = findRepoRoot()
        val report = DesignSystemGuardrail.scan(repoRoot)
        assertTrue(
            buildString {
                appendLine("Violações do guardrail de Design System:")
                report.violations.forEach {
                    appendLine("  ${it.relativePath}:${it.line} [${it.rule.id}] ${it.rule.message} -> ${it.sourceLine}")
                }
                report.baselineErrors.forEach { appendLine("  baseline inválida: $it") }
                report.staleBaseline.forEach { appendLine("  baseline desatualizada: $it") }
                if (report.violations.isNotEmpty() || report.staleBaseline.isNotEmpty() || report.baselineErrors.isNotEmpty()) {
                    appendLine("Baseline sugerida:")
                    append(DesignSystemGuardrail.suggestBaseline(repoRoot))
                }
            },
            report.isClean,
        )
    }

    @Test
    fun `uso de tokens do design system passa`() {
        val source = """
            package com.tiago.androidassistant.ui

            @Composable
            fun Home() {
                Surface(color = AppTheme.colors.surface, shape = AppTheme.shapes.medium) {
                    Column(Modifier.padding(AppTheme.spacing.md)) {
                        Text("Oi", style = AppTheme.typography.title, color = AppTheme.colors.onSurface)
                    }
                }
            }
        """.trimIndent()
        assertEquals(emptyList<DesignViolation>(), DesignSystemGuardrail.scanSource(screenPath, source))
    }

    @Test
    fun `camada do design system pode definir tokens crus`() {
        val source = """
            package com.tiago.androidassistant.ui.designsystem

            val Brand = Color(0xFF112233)
            val Gap = 16.dp
            val Label = 12.sp
            val Shape = RoundedCornerShape(8.dp)
            val Motion = tween<Float>(durationMillis = 200, easing = FastOutSlowInEasing)
            val Dark = darkColorScheme(primary = Brand)
            val Type = TextStyle(fontFamily = FontFamily.Default)
        """.trimIndent()
        assertEquals(emptyList<DesignViolation>(), DesignSystemGuardrail.scanSource(designSystemPath, source))
    }

    @Test
    fun `imports nao disparam violacoes`() {
        val source = """
            package com.tiago.androidassistant.ui

            import androidx.compose.foundation.shape.CircleShape
            import androidx.compose.foundation.shape.RoundedCornerShape
            import androidx.compose.material3.MaterialTheme
            import androidx.compose.ui.graphics.Color
            import androidx.compose.ui.text.TextStyle
            import androidx.compose.ui.unit.dp
        """.trimIndent()
        assertEquals(emptyList<DesignViolation>(), DesignSystemGuardrail.scanSource(screenPath, source))
    }

    @Test
    fun `comentarios e strings nao disparam violacoes`() {
        val source = """
            package com.tiago.androidassistant.ui

            // Color(0xFF000000) 16.dp Color.Black TextStyle(fontFamily = x)
            /*
              RoundedCornerShape(8.dp) tween(200) MaterialTheme.colorScheme
              /* comentário aninhado 12.sp Color.Red */
            */
            val a = "Color(0xFFFFFFFF) 12.sp MaterialTheme.typography"
            val b = "aspas \" Color.White 8.dp"
            val c = ${'"'}${'"'}${'"'}raw Color(0xFF123456) 4.dp${'"'}${'"'}${'"'}
        """.trimIndent()
        assertEquals(emptyList<DesignViolation>(), DesignSystemGuardrail.scanSource(screenPath, source))
    }

    @Test
    fun `detecta cada regra fora do design system`() {
        val cases = mapOf(
            "val c = Color(0xFF2E7D32)" to DesignRule.COLOR_LITERAL,
            "val c = Color.Black.copy(alpha = 0.35f)" to DesignRule.COLOR_STATIC,
            "val p = Modifier.padding(16.dp)" to DesignRule.DIMENSION_LITERAL,
            "val f = 14.sp" to DesignRule.DIMENSION_LITERAL,
            "val d = Dp(4f)" to DesignRule.DIMENSION_LITERAL,
            "val t = TextStyle(fontSize = 14.sp)" to DesignRule.TYPOGRAPHY,
            "val f = FontWeight.Bold" to DesignRule.TYPOGRAPHY,
            "val s = RoundedCornerShape(8.dp)" to DesignRule.SHAPE,
            "val s = CircleShape" to DesignRule.SHAPE,
            "val a = tween<Float>(durationMillis = 300)" to DesignRule.MOTION,
            "val a = spring(dampingRatio = 0.5f)" to DesignRule.MOTION,
            "val e = FastOutSlowInEasing" to DesignRule.MOTION,
            "val e = 300.milliseconds" to DesignRule.MOTION,
            "val c = MaterialTheme.colorScheme.primary" to DesignRule.MATERIAL_THEME_DIRECT,
            "val t = MaterialTheme.typography.bodyLarge" to DesignRule.MATERIAL_THEME_DIRECT,
            "val s = MaterialTheme.shapes.medium" to DesignRule.MATERIAL_THEME_DIRECT,
            "val t = lightColorScheme(primary = x)" to DesignRule.THEME_CONSTRUCTION,
            "val t = MaterialTheme(colorScheme = x) {}" to DesignRule.THEME_CONSTRUCTION,
        )
        for ((source, expected) in cases) {
            val found = DesignSystemGuardrail.scanSource(screenPath, source).map { it.rule }
            assertTrue("esperado ${expected.id} em: $source, veio $found", expected in found)
        }
    }

    @Test
    fun `reporta linha e trecho da violacao`() {
        val source = """
            package com.tiago.androidassistant.ui

            @Composable
            fun Home() {
                Box(Modifier.size(12.dp).background(Color.Black))
            }
        """.trimIndent()
        val violations = DesignSystemGuardrail.scanSource(screenPath, source)
        assertTrue(violations.any { it.rule == DesignRule.DIMENSION_LITERAL && it.line == 5 })
        assertTrue(violations.any { it.rule == DesignRule.COLOR_STATIC && it.line == 5 })
        assertTrue(violations.all { it.sourceLine.contains("Modifier.size(12.dp)") })
    }

    @Test
    fun `baseline exata passa e uso novo no mesmo arquivo falha`() {
        withTempRepo { root ->
            writeSource(root, screenPath, "val c = Color(0xFF000000)\n")
            writeBaseline(root, "$screenPath | color-literal=1\n")
            assertTrue(DesignSystemGuardrail.scan(root).isClean)

            writeSource(root, screenPath, "val c = Color(0xFF000000)\nval d = Color(0xFFFFFFFF)\n")
            val report = DesignSystemGuardrail.scan(root)
            assertFalse(report.isClean)
            assertEquals(1, report.violations.size)
            assertEquals(DesignRule.COLOR_LITERAL, report.violations.single().rule)
            assertEquals(2, report.violations.single().line)
        }
    }

    @Test
    fun `arquivo fora da baseline falha`() {
        withTempRepo { root ->
            writeBaseline(root, "")
            writeSource(root, screenPath, "val p = Modifier.padding(8.dp)\n")
            val report = DesignSystemGuardrail.scan(root)
            assertFalse(report.isClean)
            assertEquals(listOf(DesignRule.DIMENSION_LITERAL), report.violations.map { it.rule })
        }
    }

    @Test
    fun `baseline desatualizada falha`() {
        withTempRepo { root ->
            writeSource(root, screenPath, "val p = Modifier.padding(8.dp)\n")
            writeBaseline(root, "$screenPath | dimension-literal=2\n")
            val report = DesignSystemGuardrail.scan(root)
            assertFalse(report.isClean)
            assertTrue(report.violations.isEmpty())
            assertTrue(report.staleBaseline.single().contains("dimension-literal"))
        }
    }

    @Test
    fun `baseline com regra desconhecida falha`() {
        withTempRepo { root ->
            writeSource(root, screenPath, "val p = 1\n")
            writeBaseline(root, "$screenPath | cor=1\n")
            val report = DesignSystemGuardrail.scan(root)
            assertFalse(report.isClean)
            assertTrue(report.baselineErrors.single().contains("regra desconhecida"))
        }
    }

    @Test
    fun `entrada de baseline para arquivo inexistente ou do design system falha`() {
        withTempRepo { root ->
            writeSource(root, designSystemPath, "val c = Color(0xFF000000)\n")
            writeBaseline(
                root,
                """
                app/src/main/java/com/tiago/androidassistant/ui/Removed.kt | color-literal=1
                $designSystemPath | color-literal=1
                """.trimIndent() + "\n",
            )
            val report = DesignSystemGuardrail.scan(root)
            assertFalse(report.isClean)
            assertEquals(2, report.staleBaseline.size)
            assertTrue(report.violations.isEmpty())
        }
    }

    private fun withTempRepo(block: (File) -> Unit) {
        val root = Files.createTempDirectory("design-guardrail-test").toFile()
        try {
            root.resolve(DesignSystemGuardrail.SOURCES_DIR).mkdirs()
            block(root)
        } finally {
            root.deleteRecursively()
        }
    }

    private fun writeSource(root: File, relativePath: String, content: String) {
        val file = root.resolve(relativePath)
        val parent = file.parentFile
        if (parent != null) parent.mkdirs()
        file.writeText(content)
    }

    private fun writeBaseline(root: File, content: String) {
        val file = root.resolve(DesignSystemGuardrail.BASELINE_FILE)
        val parent = file.parentFile
        if (parent != null) parent.mkdirs()
        file.writeText(content)
    }

    private fun findRepoRoot(): File {
        val start = System.getProperty("user.dir") ?: "."
        var current: File? = File(start).absoluteFile
        while (current != null) {
            if (File(current, "settings.gradle.kts").isFile && File(current, "app/src/main/java").isDirectory) {
                return current
            }
            current = current.parentFile
        }
        error("Não encontrei a raiz do repositório a partir de $start")
    }
}
