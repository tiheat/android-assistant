package com.tiago.androidassistant.e2e

import android.Manifest
import android.content.pm.PackageManager
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.uiautomator.By
import androidx.test.uiautomator.UiDevice
import androidx.test.uiautomator.Until
import com.tiago.androidassistant.MainActivity
import com.tiago.androidassistant.R
import com.tiago.androidassistant.audio.targetContext
import com.tiago.androidassistant.core.AssistantState
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assume.assumeTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.util.regex.Pattern

/**
 * U-04: microfone **negado** no diálogo do sistema (UiAutomator): a tela avisa e oferece abrir os
 * ajustes, sem crash nem serviço. Revogar a permissão mata o processo do app (e o do teste), então
 * este teste só roda num passe próprio com a permissão já revogada antes de o processo subir:
 *
 * ```
 * adb shell pm revoke com.tiago.lume android.permission.RECORD_AUDIO
 * adb shell am instrument -w -e permissionDenied true \
 *   -e class com.tiago.androidassistant.e2e.E2ePermissionDeniedDeviceTest \
 *   com.tiago.lume.test/androidx.test.runner.AndroidJUnitRunner
 * ```
 * (`.github/scripts/run-instrumented.sh` faz isso no smoke). No passe normal é pulado.
 */
@Smoke
@RunWith(AndroidJUnit4::class)
class E2ePermissionDeniedDeviceTest {

    @get:Rule(order = 0)
    val artifacts = FailureArtifactsRule()

    @get:Rule(order = 1)
    val compose = createEmptyComposeRule()

    private var harness: E2eHarness? = null
    private var scenario: ActivityScenario<MainActivity>? = null

    @After
    fun tearDown() {
        scenario?.close()
        harness?.close()
    }

    @Test
    fun u04_microfoneNegadoAvisaEOfereceAjustes() {
        assumeTrue("só no passe com -e permissionDenied true", instrumentationArgs.getString("permissionDenied") == "true")
        assumeTrue(
            "rode com RECORD_AUDIO revogada antes (pm revoke)",
            targetContext.checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED,
        )
        wakeAndUnlock()
        val h = E2eHarness().also { harness = it }
        scenario = ActivityScenario.launch(MainActivity::class.java)
        val start = targetContext.getString(R.string.assistant_start_listening)
        // A hierarquia do Compose só existe depois da splash (ADR 0021).
        compose.waitUntil(30_000) { runCatching { compose.onAllNodesWithText(start).fetchSemanticsNodes().isNotEmpty() }.getOrDefault(false) }
        compose.onNodeWithText(start).performClick()

        // Diálogo do sistema (permissioncontroller no Android 10+, packageinstaller antes).
        val device = UiDevice.getInstance(InstrumentationRegistry.getInstrumentation())
        val deny = device.wait(Until.findObject(By.res(Pattern.compile(".*:id/permission_deny_button"))), 15_000)
        assertNotNull("diálogo de permissão não apareceu", deny)
        deny.click()

        val denied = targetContext.getString(R.string.assistant_denied_notice)
        compose.waitUntil(15_000) { compose.onAllNodesWithText(denied, substring = true).fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithText(targetContext.getString(R.string.assistant_open_app_settings)).assertExists()
        assertEquals("escuta não começa sem microfone", AssistantState.Stopped, h.controller.state.value)
        assertEquals(0, h.mic.opens)
        e2eLog("U-04: aviso de permissão negada exibido")
    }

    private fun androidx.compose.ui.test.SemanticsNodeInteraction.assertExists() = assertExists()
}
