package com.tiago.androidassistant.voice

import com.tiago.androidassistant.e2e.Full
import android.app.Activity
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.runner.lifecycle.ActivityLifecycleMonitorRegistry
import androidx.test.runner.lifecycle.Stage
import com.tiago.androidassistant.audio.log
import com.tiago.androidassistant.audio.targetContext
import com.tiago.androidassistant.core.VoiceRebindPolicy
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Regressão do A32: papel de assistente mantido, mas o sistema sem conexão com o serviço de voz
 * depois de uma parada forçada (`dumpsys voiceinteraction`: `mBound=true mService=null`). A wake
 * word caía na notificação (só heads-up com a tela ligada) e o painel não abria.
 *
 * O `am instrument` faz exatamente essa parada forçada, então o teste começa nesse estado (a
 * carência de 30 s após o processo subir é zerada aqui; em uso real ela evita religar no boot). Não
 * mexe no papel (mexer religaria o serviço e esconderia o problema). Só com `-e wakeSurface true`.
 * ```
 * adb -s emulator-5554 shell am instrument -w -e wakeSurface true \
 *   -e class com.tiago.androidassistant.voice.VoiceServiceRebindDeviceTest \
 *   com.tiago.androidassistant.test/androidx.test.runner.AndroidJUnitRunner
 * ```
 */
@Full
@RunWith(AndroidJUnit4::class)
class VoiceServiceRebindDeviceTest {

    private val instrumentation get() = InstrumentationRegistry.getInstrumentation()

    private fun shell(cmd: String): String =
        instrumentation.uiAutomation.executeShellCommand(cmd).use { pfd ->
            android.os.ParcelFileDescriptor.AutoCloseInputStream(pfd).bufferedReader().readText()
        }

    private fun resumedAssistActivity(): Activity? {
        var found: Activity? = null
        instrumentation.runOnMainSync {
            found = ActivityLifecycleMonitorRegistry.getInstance()
                .getActivitiesInStage(Stage.RESUMED)
                .firstOrNull { it is AssistActivity }
        }
        return found
    }

    @Before
    fun setUp() {
        assumeTrue("só com -e wakeSurface true (emulador)", InstrumentationRegistry.getArguments().getString("wakeSurface") == "true")
        assumeTrue("assistente digital só no Android 12+", AssistantRole.isSupported(targetContext))
        // O am instrument acabou de subir o processo: sem zerar a carência a política não religa.
        VoiceServiceBinding.startupGraceMs = 0
        assumeTrue(
            "o app precisa ser o assistente (cmd role add-role-holder android.app.role.ASSISTANT ${targetContext.packageName})",
            VoiceServiceBinding.isAssistant(targetContext),
        )
    }

    @After
    fun tearDown() {
        VoiceServiceBinding.startupGraceMs = VoiceRebindPolicy.STARTUP_GRACE_MS
        if (InstrumentationRegistry.getArguments().getString("wakeSurface") != "true") return
        instrumentation.runOnMainSync {
            ActivityLifecycleMonitorRegistry.getInstance().getActivitiesInStage(Stage.RESUMED)
                .filterIsInstance<AssistActivity>().forEach { it.finish() }
        }
    }

    @Test
    fun wakeWordReligaOServicoDeVozEAbreOPainel() {
        shell("input keyevent KEYCODE_WAKEUP")
        shell("wm dismiss-keyguard")
        shell("input keyevent KEYCODE_HOME")
        Thread.sleep(2_000)
        val voiceState = shell("dumpsys voiceinteraction").lineSequence().firstOrNull { "mBound=" in it }?.trim()
        log("antes: active=${AssistantInteractionService.active != null} $voiceState")
        assumeTrue("serviço de voz já vinculado: o estado da regressão não se reproduziu", AssistantInteractionService.active == null)

        val t0 = SystemClock.elapsedRealtime()
        Handler(Looper.getMainLooper()).post { SystemAssistantSurface(targetContext).showForWake() }
        val end = t0 + 8_000
        while (resumedAssistActivity() == null && SystemClock.elapsedRealtime() < end) Thread.sleep(100)
        val elapsed = SystemClock.elapsedRealtime() - t0

        val activity = resumedAssistActivity()
        assertNotNull("painel deveria abrir depois de religar o serviço de voz", activity)
        assertEquals(AssistActivity.SOURCE_WAKE, activity!!.intent.getStringExtra(AssistActivity.EXTRA_SOURCE))
        assertNotNull("serviço de voz deveria estar vinculado", AssistantInteractionService.active)
        assertTrue("o papel de assistente continua com o app", VoiceServiceBinding.isAssistant(targetContext))
        log("painel aberto ${elapsed} ms depois da wake word, com o serviço de voz religado")
    }

    /**
     * Sem o papel e sem "Aparecer sobre outros apps" (no Android 15+ não há isenção): com o
     * aparelho em uso fica a notificação do painel (heads-up; tocar abre o painel).
     */
    @Test
    fun semOPapelCaiNaNotificacaoDoPainel() {
        val pkg = targetContext.packageName
        // Reinstalar o APK zera POST_NOTIFICATIONS (Android 13+): concede para o fallback aparecer.
        if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.TIRAMISU) {
            runCatching { instrumentation.uiAutomation.grantRuntimePermission(pkg, android.Manifest.permission.POST_NOTIFICATIONS) }
        }
        assumeTrue(
            "notificações desligadas para o app: o fallback não tem superfície (ver ADR 0016)",
            androidx.core.app.NotificationManagerCompat.from(targetContext).areNotificationsEnabled(),
        )
        try {
            shell("cmd role remove-role-holder android.app.role.ASSISTANT $pkg 0")
            val end = SystemClock.elapsedRealtime() + 5_000
            while (VoiceServiceBinding.isAssistant(targetContext) && SystemClock.elapsedRealtime() < end) Thread.sleep(100)
            shell("input keyevent KEYCODE_WAKEUP")
            shell("wm dismiss-keyguard")
            shell("input keyevent KEYCODE_HOME")
            Thread.sleep(1_000)
            val nm = targetContext.getSystemService(android.app.NotificationManager::class.java)
            Handler(Looper.getMainLooper()).post { SystemAssistantSurface(targetContext).showForWake() }
            val until = SystemClock.elapsedRealtime() + 5_000
            while (nm.activeNotifications.none { it.id == 1003 } && SystemClock.elapsedRealtime() < until) Thread.sleep(100)
            assertTrue("notificação do painel deveria estar ativa", nm.activeNotifications.any { it.id == 1003 })
            log("sem o papel: notificação do painel publicada")
        } finally {
            WakePanelNotification.cancel(targetContext)
            shell("cmd role add-role-holder android.app.role.ASSISTANT $pkg 0")
        }
    }
}
