package com.tiago.androidassistant.voice

import com.tiago.androidassistant.e2e.Full
import android.content.Intent
import android.media.AudioManager
import android.os.Handler
import android.os.Looper
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.runner.lifecycle.ActivityLifecycleMonitorRegistry
import androidx.test.runner.lifecycle.Stage
import com.tiago.androidassistant.AppContainer
import com.tiago.androidassistant.MainActivity
import com.tiago.androidassistant.audio.log
import com.tiago.androidassistant.audio.targetContext
import com.tiago.androidassistant.core.AssistantState
import com.tiago.androidassistant.service.AssistantService
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Microfone real (AudioRecord do app) ao longo do painel da wake word: a política de captura
 * concorrente do Android pode silenciar o cliente (`isClientSilenced`) sem erro nenhum, e o KWS
 * passa a receber zeros. Mede escutando em segundo plano, com o painel aberto pela wake word,
 * depois de reabrir o microfone com o painel no topo e depois de fechar o painel.
 * Só com `-e wakeSurface true` (mexe no papel de assistente e na tela).
 */
@Full
@RunWith(AndroidJUnit4::class)
class WakeMicPolicyDeviceTest {

    private val instrumentation get() = InstrumentationRegistry.getInstrumentation()
    private val pkg get() = targetContext.packageName
    private val enabled get() = InstrumentationRegistry.getArguments().getString("wakeSurface") == "true"
    private val controller get() = AppContainer.get(targetContext).assistantController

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

    private fun resumedAssist(): Boolean {
        var found = false
        instrumentation.runOnMainSync {
            found = ActivityLifecycleMonitorRegistry.getInstance().getActivitiesInStage(Stage.RESUMED).any { it is AssistActivity }
        }
        return found
    }

    /** Capturas ativas do app: (fonte, silenciada). */
    private fun recordings(): List<Pair<Int, Boolean>> =
        targetContext.getSystemService(AudioManager::class.java).activeRecordingConfigurations
            .map { it.clientAudioSource to it.isClientSilenced }

    @Before
    fun setUp() {
        assumeTrue("só com -e wakeSurface true", enabled)
        shell("cmd role add-role-holder android.app.role.ASSISTANT $pkg 0")
        runCatching { waitFor(5_000, "vínculo") { AssistantInteractionService.active != null } }.onFailure {
            shell("cmd role remove-role-holder android.app.role.ASSISTANT $pkg 0")
            Thread.sleep(1_000)
            shell("cmd role add-role-holder android.app.role.ASSISTANT $pkg 0")
        }
        waitFor(20_000, "VoiceInteractionService vinculado") { AssistantInteractionService.active != null }
    }

    @After
    fun tearDown() {
        if (!enabled) return
        instrumentation.runOnMainSync {
            ActivityLifecycleMonitorRegistry.getInstance().getActivitiesInStage(Stage.RESUMED)
                .filterIsInstance<AssistActivity>().forEach { it.finish() }
        }
        AssistantService.stop(targetContext)
    }

    @Test
    fun microfoneNaoESilenciadoPeloPainelDaWakeWord() = runBlocking {
        val seen = mutableMapOf<String, List<Pair<Int, Boolean>>>()
        fun snap(phase: String) {
            val r = recordings()
            seen[phase] = r
            log("mic[$phase]: $r")
        }
        shell("input keyevent KEYCODE_WAKEUP")
        shell("wm dismiss-keyguard")
        instrumentation.startActivitySync(
            Intent(targetContext, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
        )
        // FGS de microfone precisa do app visível.
        assertEquals(null, AssistantService.start(targetContext))
        withTimeout(600_000) { controller.state.first { it == AssistantState.Listening } }
        Thread.sleep(1_500)
        snap("app visível")

        shell("input keyevent KEYCODE_HOME")
        Thread.sleep(2_000)
        snap("segundo plano")

        Handler(Looper.getMainLooper()).post { SystemAssistantSurface(targetContext).showForWake() }
        waitFor(10_000, "painel da wake word") { resumedAssist() }
        Thread.sleep(1_500)
        snap("painel aberto, mesmo AudioRecord")

        // Turno sem fala: o microfone fecha e reabre com o painel no topo.
        controller.invoke()
        withTimeout(10_000) { controller.state.first { it is AssistantState.Capturing } }
        withTimeout(30_000) { controller.state.first { it == AssistantState.Listening } }
        Thread.sleep(1_500)
        snap("painel aberto, AudioRecord reaberto")

        instrumentation.runOnMainSync {
            ActivityLifecycleMonitorRegistry.getInstance().getActivitiesInStage(Stage.RESUMED)
                .filterIsInstance<AssistActivity>().forEach { it.finish() }
        }
        Thread.sleep(2_000)
        snap("painel fechado")

        log("resumo: $seen")
        for ((phase, r) in seen) {
            assertEquals("$phase: uma captura", 1, r.size)
            assertEquals("$phase: silenciada", false, r.single().second)
        }
    }
}
