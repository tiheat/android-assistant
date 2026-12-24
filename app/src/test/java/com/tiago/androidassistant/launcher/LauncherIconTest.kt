package com.tiago.androidassistant.launcher

import com.tiago.androidassistant.ui.designsystem.LumeThemeId
import java.io.File
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class LauncherIconTest {
    private class FakeComponents(initial: Set<LauncherIcon> = setOf(LauncherIcon.CREME)) : LauncherComponents {
        val enabled = initial.toMutableSet()
        val calls = mutableListOf<Pair<LauncherIcon, Boolean>>()
        override fun isEnabled(icon: LauncherIcon) = icon in enabled
        override fun setEnabled(icon: LauncherIcon, enabled: Boolean) {
            calls += icon to enabled
            if (enabled) this.enabled += icon else this.enabled -= icon
        }
    }

    @Test
    fun cadaTemaTemUmAliasProprio() {
        assertEquals(LumeThemeId.entries.toSet(), LauncherIcon.entries.map { it.theme }.toSet())
        LumeThemeId.entries.forEach { assertEquals(it, LauncherIcon.forTheme(it).theme) }
        assertEquals(LauncherIcon.entries.size, LauncherIcon.entries.map { it.className }.toSet().size)
    }

    @Test
    fun trocaDeTemaLigaOAliasNovoAntesDeDesligarOAntigoEDeixaUmSo() {
        val c = FakeComponents()
        LauncherIconSync(c).apply(LumeThemeId.FLORESTA)
        assertEquals(setOf(LauncherIcon.FLORESTA), c.enabled)
        assertEquals(LauncherIcon.FLORESTA to true, c.calls.first())
    }

    @Test
    fun jaSincronizadoNaoMexeEmNada() {
        val c = FakeComponents(setOf(LauncherIcon.MARE))
        LauncherIconSync(c).apply(LumeThemeId.MARE)
        assertTrue(c.calls.isEmpty())
    }

    @Test
    fun estadoInconsistenteConvergeParaUmAliasSo() {
        val c = FakeComponents(setOf(LauncherIcon.CREME, LauncherIcon.LAVANDA))
        LauncherIconSync(c).apply(LumeThemeId.LAVANDA)
        assertEquals(setOf(LauncherIcon.LAVANDA), c.enabled)
        c.enabled.clear()
        LauncherIconSync(c).apply(LumeThemeId.CREME)
        assertEquals(setOf(LauncherIcon.CREME), c.enabled)
    }

    @Test
    fun followAplicaOTemaSalvoNoStartEAsTrocasSeguintes() {
        val c = FakeComponents() // primeiro launch/upgrade: só o Creme (manifest)
        runBlocking {
            LauncherIconSync(c).follow(flowOf(LumeThemeId.MARE, LumeThemeId.MARE, LumeThemeId.CREME))
        }
        assertEquals(setOf(LauncherIcon.CREME), c.enabled)
        assertEquals(listOf(LauncherIcon.MARE to true, LauncherIcon.CREME to false, LauncherIcon.CREME to true, LauncherIcon.MARE to false), c.calls)
    }

    @Test
    fun manifestTemUmAliasLauncherPorTemaSoOCremeHabilitadoESemLauncherNaMainActivity() {
        val manifest = listOf("src/main/AndroidManifest.xml", "app/src/main/AndroidManifest.xml")
            .map(::File).first { it.exists() }.readText()
        val aliases = Regex("<activity-alias(.*?)</activity-alias>", RegexOption.DOT_MATCHES_ALL)
            .findAll(manifest).map { it.value }.toList()
        assertEquals(LauncherIcon.entries.size, aliases.size)
        LauncherIcon.entries.forEach { icon ->
            val alias = aliases.single { it.contains("android:name=\"${icon.className.replace("com.tiago.androidassistant", "")}\"") }
            assertTrue(alias.contains("android.intent.category.LAUNCHER"))
            assertTrue(alias.contains("android:enabled=\"${icon == LauncherIcon.CREME}\""))
        }
        val main = Regex("<activity\\s[^>]*MainActivity.*?/>", RegexOption.DOT_MATCHES_ALL).find(manifest)!!.value
        assertTrue(!main.contains("LAUNCHER"))
    }
}
