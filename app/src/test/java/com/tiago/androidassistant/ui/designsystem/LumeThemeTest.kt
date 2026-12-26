package com.tiago.androidassistant.ui.designsystem

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.graphics.luminance
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class LumeThemeTest {

    @Test
    fun `chaves salvas resolvem tema e modo com padrao Creme e Sistema`() {
        assertEquals(LumeThemeId.CREME, LumeThemeId.fromKey(null))
        assertEquals(LumeThemeId.CREME, LumeThemeId.fromKey("desconhecido"))
        assertEquals(LumeThemeId.MARE, LumeThemeId.fromKey("mare"))
        assertEquals(LumeThemeId.LAVANDA, LumeThemeId.fromKey("lavanda"))
        assertEquals(LumeThemeId.FLORESTA, LumeThemeId.fromKey("floresta"))
        assertEquals(AppearanceMode.SYSTEM, AppearanceMode.fromKey(null))
        assertEquals(AppearanceMode.SYSTEM, AppearanceMode.fromKey("auto"))
        assertEquals(AppearanceMode.DARK, AppearanceMode.fromKey("dark"))
        assertEquals(AppearanceSettings(LumeThemeId.CREME, AppearanceMode.SYSTEM), AppearanceSettings())
    }

    @Test
    fun `chaves sao estaveis para o DataStore`() {
        assertEquals(listOf("creme", "mare", "lavanda", "floresta"), LumeThemeId.entries.map { it.key })
        assertEquals(listOf("system", "light", "dark"), AppearanceMode.entries.map { it.key })
    }

    @Test
    fun `modo sistema segue o Android e claro ou escuro fixam`() {
        assertTrue(AppearanceMode.SYSTEM.resolveDark(isSystemDark = true))
        assertFalse(AppearanceMode.SYSTEM.resolveDark(isSystemDark = false))
        assertFalse(AppearanceMode.LIGHT.resolveDark(isSystemDark = true))
        assertTrue(AppearanceMode.DARK.resolveDark(isSystemDark = false))
    }

    @Test
    fun `catalogo traz os valores aprovados da especificacao`() {
        assertEquals(Color(0xFFFBF3EA), LumeThemeCatalog.theme(LumeThemeId.CREME, false).background)
        assertEquals(Color(0xFF1B1411), LumeThemeCatalog.theme(LumeThemeId.CREME, true).background)
        assertEquals(Color(0xFFF1F7F6), LumeThemeCatalog.theme(LumeThemeId.MARE, false).background)
        assertEquals(Color(0xFF0E1A1D), LumeThemeCatalog.theme(LumeThemeId.MARE, true).background)
        assertEquals(Color(0xFFF8F2FA), LumeThemeCatalog.theme(LumeThemeId.LAVANDA, false).background)
        assertEquals(Color(0xFF17111D), LumeThemeCatalog.theme(LumeThemeId.LAVANDA, true).background)
        assertEquals(Color(0xFFF3F6EE), LumeThemeCatalog.theme(LumeThemeId.FLORESTA, false).background)
        assertEquals(Color(0xFF11170F), LumeThemeCatalog.theme(LumeThemeId.FLORESTA, true).background)
        assertEquals(Color(0xFFB85432), LumeThemeCatalog.theme(LumeThemeId.CREME, false).primary)
        assertEquals(Color(0xFF5ED8CB), LumeThemeCatalog.theme(LumeThemeId.MARE, true).primary)
    }

    @Test
    fun `os oito pares tema e modo sao distintos`() {
        val all = LumeThemeId.entries.flatMap { id -> listOf(false, true).map { LumeThemeCatalog.theme(id, it) } }
        assertEquals(8, all.toSet().size)
    }

    @Test
    fun `pares de texto passam contraste AA em todos os temas e modos`() {
        for (id in LumeThemeId.entries) {
            for (dark in listOf(false, true)) {
                val c = LumeThemeCatalog.theme(id, dark)
                val pairs = mapOf(
                    "ink/bg" to (c.onBackground to c.background),
                    "muted/bg" to (c.muted to c.background),
                    "muted/surface" to (c.muted to c.surface),
                    "muted/surface2" to (c.muted to c.surfaceContainer),
                    "onPrimary/primary" to (c.onPrimary to c.primary),
                    "onPrimarySoft" to (c.onPrimaryContainer to c.primaryContainer),
                    "onSecondarySoft" to (c.onSecondaryContainer to c.secondaryContainer),
                    "onTertiarySoft" to (c.onTertiaryContainer to c.tertiaryContainer),
                    "onSuccessSoft" to (c.onSuccessContainer to c.successContainer),
                    "onWarningSoft" to (c.onWarningContainer to c.warningContainer),
                    "onErrorSoft" to (c.onErrorContainer to c.errorContainer),
                )
                for ((name, pair) in pairs) {
                    val ratio = contrast(pair.first, pair.second)
                    assertTrue("$id ${if (dark) "escuro" else "claro"} $name = $ratio", ratio >= 4.5f)
                }
            }
        }
    }

    @Test
    fun `cores de estado e acao passam 3 para 1 como elemento nao textual`() {
        for (id in LumeThemeId.entries) {
            for (dark in listOf(false, true)) {
                val c = LumeThemeCatalog.theme(id, dark)
                val accents = mapOf(
                    "primary" to c.primary, "secondary" to c.secondary, "tertiary" to c.tertiary,
                    "success" to c.success, "warning" to c.warning, "error" to c.error,
                )
                for ((name, accent) in accents) {
                    for ((bgName, bg) in mapOf("bg" to c.background, "surface" to c.surface)) {
                        val ratio = contrast(accent, bg)
                        assertTrue("$id ${if (dark) "escuro" else "claro"} $name/$bgName = $ratio", ratio >= 3f)
                    }
                }
            }
        }
    }

    @Test
    fun `onPrimary sobre secondary e error passa AA e sobre tertiary passa 3 para 1`() {
        // onSecondary/onError/onTertiary do ColorScheme M3 derivam de onPrimary. O app não
        // desenha texto sobre tertiary preenchido; Creme claro fica em 4,09 (aceito pelo usuário,
        // ADR 0009). outlineStrong (1,6–2,4:1) também foi aceito e não é cobrado aqui.
        for (id in LumeThemeId.entries) {
            for (dark in listOf(false, true)) {
                val c = LumeThemeCatalog.theme(id, dark)
                val tag = "$id ${if (dark) "escuro" else "claro"}"
                assertTrue("$tag onPrimary/secondary", contrast(c.onPrimary, c.secondary) >= 4.5f)
                assertTrue("$tag onPrimary/error", contrast(c.onPrimary, c.error) >= 4.5f)
                assertTrue("$tag onPrimary/tertiary", contrast(c.onPrimary, c.tertiary) >= 3f)
            }
        }
    }

    private fun contrast(fg: Color, bg: Color): Float {
        val a = fg.compositeOver(bg).luminance() + 0.05f
        val b = bg.luminance() + 0.05f
        return maxOf(a, b) / minOf(a, b)
    }

    @Test
    fun `fases ativas animam e passivas ficam estaticas`() {
        val active = LumeOrbPhase.entries.filter { it.isActive }.toSet()
        assertEquals(
            setOf(LumeOrbPhase.LISTEN, LumeOrbPhase.CAPTURE, LumeOrbPhase.TRANSCRIBE, LumeOrbPhase.THINK, LumeOrbPhase.SPEAK),
            active,
        )
        assertEquals(setOf(LumeOrbPhase.LISTEN, LumeOrbPhase.CAPTURE), LumeOrbPhase.entries.filter { it.hasEars }.toSet())
    }

    @Test
    fun `a cor do Lume e identica em todas as fases em todos os temas e modos`() {
        // Cor única por tema/modo (ADR 0009): o orbe só lê lumeA/lumeB, sem seleção por fase.
        val fields = LumeOrbColors::class.java.declaredFields.map { it.name }.filterNot { it == "Companion" || it.startsWith("$") }.toSet()
        assertEquals(setOf("lumeA", "lumeB", "foreground", "face"), fields)
        val perTheme = LumeThemeId.entries.map { id ->
            listOf(false, true).map { dark ->
                val c = LumeThemeCatalog.theme(id, dark)
                c.orb.lumeA to c.orb.lumeB
            }
        }
        // Pares distintos entre temas (cada tema tem a sua cor) e iguais para qualquer fase.
        assertEquals(8, perTheme.flatten().toSet().size)
        for (phase in LumeOrbPhase.entries) {
            for (id in LumeThemeId.entries) {
                for (dark in listOf(false, true)) {
                    val c = LumeThemeCatalog.theme(id, dark)
                    assertEquals("$phase $id", c.orb.lumeA to c.orb.lumeB, c.orb.gradient(phase))
                }
            }
        }
    }

    @Test
    fun `lume segue a familia primary do tema`() {
        assertEquals(Color(0xFFFFC3A8), LumeThemeCatalog.theme(LumeThemeId.CREME, false).orb.lumeA)
        assertEquals(Color(0xFFCC6B49), LumeThemeCatalog.theme(LumeThemeId.CREME, false).orb.lumeB)
        assertEquals(Color(0xFF3FA89E), LumeThemeCatalog.theme(LumeThemeId.MARE, true).orb.lumeB)
        assertEquals(Color(0xFF9A6BC0), LumeThemeCatalog.theme(LumeThemeId.LAVANDA, false).orb.lumeB)
        assertEquals(Color(0xFF6A9E7C), LumeThemeCatalog.theme(LumeThemeId.FLORESTA, true).orb.lumeB)
    }

    @Test
    fun `movimento segue os tokens da especificacao`() {
        val m = LumeMotion()
        assertEquals(160, m.closeSheetMs)
        assertEquals(180, m.cancelDragMs)
        assertEquals(220, m.confirmSwipeMs)
        assertEquals(240, m.openAppMs)
        assertEquals(4800, m.blinkMs)
        assertEquals(1300, m.thoughtMs)
    }

    @Test
    fun `conjunto de icones locais tem os 19 do minimo`() {
        assertEquals(25, LumeIcons.all.size)
        assertEquals(25, LumeIcons.all.map { it.name }.toSet().size)
    }
}
