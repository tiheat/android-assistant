package com.tiago.androidassistant.launcher

import android.content.ComponentName
import android.content.Intent
import android.content.pm.PackageManager
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.tiago.androidassistant.AppContainer
import com.tiago.androidassistant.audio.targetContext
import com.tiago.androidassistant.e2e.Full
import com.tiago.androidassistant.ui.designsystem.LumeThemeId
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.fail
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Ícone do launcher por tema (ADR 0023, cenário V-14): trocar o tema salvo habilita só o alias do
 * tema e o resolve de MAIN/LAUNCHER devolve esse alias. A troca usa DONT_KILL_APP (o teste não
 * perde o processo) e o tema original é restaurado no fim.
 */
@Full
@RunWith(AndroidJUnit4::class)
class LauncherIconDeviceTest {

    private val pm: PackageManager get() = targetContext.packageManager
    private val repo get() = AppContainer.get(targetContext).settingsRepository

    private fun enabled(icon: LauncherIcon) = AndroidLauncherComponents(targetContext).isEnabled(icon)

    private fun launcherClass(): List<String> =
        pm.queryIntentActivities(
            Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER).setPackage(targetContext.packageName),
            0,
        ).map { it.activityInfo.name }

    private fun awaitOnly(icon: LauncherIcon) {
        val deadline = System.currentTimeMillis() + 10_000
        while (System.currentTimeMillis() < deadline) {
            if (LauncherIcon.entries.all { enabled(it) == (it == icon) } && launcherClass() == listOf(icon.className)) return
            Thread.sleep(100)
        }
        fail("esperava só ${icon.className}; habilitados=${LauncherIcon.entries.filter(::enabled)}, launcher=${launcherClass()}")
    }

    @Test
    fun v14_trocarOTemaTrocaOAliasDoLauncher() {
        val original = runBlocking { repo.appearance.first().themeId }
        try {
            LumeThemeId.entries.forEach { theme ->
                runBlocking { repo.setThemeId(theme) }
                awaitOnly(LauncherIcon.forTheme(theme))
            }
            assertEquals(1, launcherClass().size)
            // MainActivity continua abrível por componente (notificação, painel, testes).
            pm.getActivityInfo(ComponentName(targetContext.packageName, "com.tiago.androidassistant.MainActivity"), 0)
        } finally {
            runBlocking { repo.setThemeId(original) }
            awaitOnly(LauncherIcon.forTheme(original))
        }
    }
}
