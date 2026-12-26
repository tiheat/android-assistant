package com.tiago.androidassistant.launcher

import com.tiago.androidassistant.ui.designsystem.LumeThemeId
import java.io.File
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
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
    fun followNaoMexeNoIconeComOAppEmPrimeiroPlano_regressaoFechavaAoTrocarDeTema() = runTest {
        val c = FakeComponents() // aberto pelo alias Creme
        val fg = MutableStateFlow(true)
        val themes = MutableStateFlow(LumeThemeId.CREME)
        val job = launch { LauncherIconSync(c).follow(themes, fg) }
        advanceTimeBy(10_000)
        themes.value = LumeThemeId.MARE // troca em Configurações > Aparência, app visível
        advanceTimeBy(10_000)
        assertEquals(emptyList<Pair<LauncherIcon, Boolean>>(), c.calls) // desabilitar o alias aberto fecha a task
        assertEquals(setOf(LauncherIcon.CREME), c.enabled)
        job.cancel()
    }

    @Test
    fun followAplicaOTemaSalvoSoDepoisDeIrParaSegundoPlano() = runTest {
        val c = FakeComponents()
        val fg = MutableStateFlow(true)
        val themes = MutableStateFlow(LumeThemeId.MARE)
        val job = launch { LauncherIconSync(c).follow(themes, fg) }
        advanceTimeBy(10_000)
        assertTrue(c.calls.isEmpty())
        fg.value = false
        advanceTimeBy(LauncherIconSync.BACKGROUND_GRACE_MS - 1)
        assertTrue(c.calls.isEmpty())
        advanceTimeBy(2)
        assertEquals(setOf(LauncherIcon.MARE), c.enabled)
        assertEquals(listOf(LauncherIcon.MARE to true, LauncherIcon.CREME to false), c.calls)
        job.cancel()
    }

    @Test
    fun followCancelaAEsperaSeOAppVoltaAoPrimeiroPlano() = runTest {
        val c = FakeComponents()
        val fg = MutableStateFlow(false)
        val themes = MutableStateFlow(LumeThemeId.MARE)
        val job = launch { LauncherIconSync(c).follow(themes, fg) }
        advanceTimeBy(LauncherIconSync.BACKGROUND_GRACE_MS / 2)
        fg.value = true // recriação/rotação ou usuário voltou
        advanceTimeBy(10_000)
        assertTrue(c.calls.isEmpty())
        job.cancel()
    }

    @Test
    fun followEmSegundoPlanoAplicaCadaTrocaSemRepetir() = runTest {
        val c = FakeComponents()
        val themes = MutableStateFlow(LumeThemeId.MARE)
        val job = launch { LauncherIconSync(c).follow(themes, MutableStateFlow(false)) }
        advanceTimeBy(10_000)
        themes.value = LumeThemeId.CREME
        advanceTimeBy(10_000)
        assertEquals(setOf(LauncherIcon.CREME), c.enabled)
        assertEquals(listOf(LauncherIcon.MARE to true, LauncherIcon.CREME to false, LauncherIcon.CREME to true, LauncherIcon.MARE to false), c.calls)
        job.cancel()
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
