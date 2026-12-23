package com.tiago.androidassistant.voice

import com.tiago.androidassistant.e2e.Full
import android.app.Activity
import android.app.KeyguardManager
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.runner.lifecycle.ActivityLifecycleMonitorRegistry
import androidx.test.runner.lifecycle.Stage
import com.tiago.androidassistant.audio.log
import com.tiago.androidassistant.audio.targetContext
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Painel da wake word com o app fora da tela: "Hey Jarvis" → [SystemAssistantSurface] →
 * `showSession()` → [AssistActivity] (origem wake), em segundo plano e com a tela bloqueada.
 *
 * Mexe no aparelho (papel de assistente, tecla Home, tela, PIN temporário 1234): só roda com
 * `-e wakeSurface true` e pensado para o emulador.
 * ```
 * adb -s emulator-5554 shell am instrument -w -e wakeSurface true \
 *   -e class com.tiago.androidassistant.voice.WakeSurfaceDeviceTest \
 *   com.tiago.androidassistant.test/androidx.test.runner.AndroidJUnitRunner
 * ```
 */
@Full
@RunWith(AndroidJUnit4::class)
class WakeSurfaceDeviceTest {

    private val instrumentation get() = InstrumentationRegistry.getInstrumentation()
    private val pkg get() = targetContext.packageName

    private fun shell(cmd: String): String =
        instrumentation.uiAutomation.executeShellCommand(cmd).use { pfd ->
            android.os.ParcelFileDescriptor.AutoCloseInputStream(pfd).bufferedReader().readText()
        }

    private fun waitFor(timeoutMs: Long, what: String, condition: () -> Boolean) {
        val end = System.currentTimeMillis() + timeoutMs
        while (System.currentTimeMillis() < end) {
            if (condition()) return
            Thread.sleep(200)
        }
        throw AssertionError("tempo esgotado: $what")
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
        // O am instrument faz parada forçada e sobe um processo novo; se o papel já estava
        // concedido, o sistema não religa o serviço de voz nele. Tirar e devolver força o bind.
        shell("cmd role remove-role-holder android.app.role.ASSISTANT $pkg 0")
        Thread.sleep(1_000)
        shell("cmd role add-role-holder android.app.role.ASSISTANT $pkg 0")
        waitFor(20_000, "VoiceInteractionService vinculado") { AssistantInteractionService.active != null }
    }

    @After
    fun tearDown() {
        if (InstrumentationRegistry.getArguments().getString("wakeSurface") != "true") return
        instrumentation.runOnMainSync {
            ActivityLifecycleMonitorRegistry.getInstance().getActivitiesInStage(Stage.RESUMED)
                .filterIsInstance<AssistActivity>().forEach { it.finish() }
        }
        shell("locksettings clear --old 1234")
        shell("input keyevent KEYCODE_WAKEUP")
    }

    private fun showForWake() {
        Handler(Looper.getMainLooper()).post { SystemAssistantSurface(targetContext).showForWake() }
    }

    @Test
    fun painelAbreComAppEmSegundoPlano() {
        shell("input keyevent KEYCODE_WAKEUP")
        shell("wm dismiss-keyguard")
        shell("input keyevent KEYCODE_HOME")
        Thread.sleep(1_000)
        assertTrue("app deveria estar fora da tela", !AppVisibility.isVisible)

        showForWake()
        waitFor(10_000, "AssistActivity em RESUMED") { resumedAssistActivity() != null }
        val activity = resumedAssistActivity()
        assertNotNull(activity)
        assertEquals(AssistActivity.SOURCE_WAKE, activity!!.intent.getStringExtra(AssistActivity.EXTRA_SOURCE))
        log("painel da wake word aberto em segundo plano")
    }

    @Test
    fun painelAbreSobreATelaBloqueadaEApagada() {
        shell("locksettings set-pin 1234")
        shell("input keyevent KEYCODE_SLEEP")
        val keyguard = targetContext.getSystemService(KeyguardManager::class.java)
        val power = targetContext.getSystemService(PowerManager::class.java)
        waitFor(10_000, "tela apagada e bloqueada") { !power.isInteractive && keyguard.isKeyguardLocked }

        showForWake()
        waitFor(10_000, "AssistActivity em RESUMED sobre o keyguard") { resumedAssistActivity() != null }
        assertTrue("tela deveria acender (turnScreenOn)", power.isInteractive)
        assertTrue("continua bloqueado: painel por cima do keyguard", keyguard.isKeyguardLocked)
        log("painel da wake word sobre a tela bloqueada; interactive=${power.isInteractive}")
    }

    /**
     * Regressão do A32 (Android 13): aberto com a tela apagada, o sistema para a atividade antes
     * de acender a tela; esse stop fechava o painel ~1 s depois de aparecer. Aqui a sessão é
     * aberta direto, sem acender a tela antes (só o turnScreenOn da atividade), e o painel tem
     * de continuar aberto.
     */
    @Test
    fun painelAbertoComATelaApagadaNaoFechaSozinho() {
        shell("locksettings set-pin 1234")
        shell("input keyevent KEYCODE_SLEEP")
        val keyguard = targetContext.getSystemService(KeyguardManager::class.java)
        val power = targetContext.getSystemService(PowerManager::class.java)
        waitFor(10_000, "tela apagada e bloqueada") { !power.isInteractive && keyguard.isKeyguardLocked }

        Handler(Looper.getMainLooper()).post { AssistantInteractionService.showSessionForWake() }
        waitFor(10_000, "AssistActivity em RESUMED") { resumedAssistActivity() != null }
        Thread.sleep(4_000)
        assertNotNull("painel deveria continuar aberto sobre o bloqueio", resumedAssistActivity())
        assertTrue("tela deveria estar acesa", power.isInteractive)
        log("painel aberto com a tela apagada continua visível")
    }
}
