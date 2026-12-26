package com.tiago.androidassistant.e2e

import android.content.pm.ActivityInfo
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTextReplacement
import androidx.test.core.app.ActivityScenario
import androidx.test.espresso.Espresso
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.runner.lifecycle.ActivityLifecycleMonitorRegistry
import androidx.test.runner.lifecycle.Stage
import com.tiago.androidassistant.AppContainer
import com.tiago.androidassistant.MainActivity
import com.tiago.androidassistant.R
import com.tiago.androidassistant.audio.targetContext
import com.tiago.androidassistant.core.AssistantState
import com.tiago.androidassistant.core.isTurnActive
import com.tiago.androidassistant.data.AgentSettings
import com.tiago.androidassistant.service.AssistantService
import com.tiago.androidassistant.voice.AssistActivity
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Girar a tela (recriar a Activity) não perde estado (ADR 0032): rascunho do campo de texto,
 * conversa e tela de navegação na principal; o que foi digitado em Configurações e ainda não salvo;
 * e o painel não refaz a invocação. Microfone/TTS fakes e LLM no [FakeLlmServer] (TestHooks); nada é
 * salvo nas configurações.
 */
@Full
@RunWith(AndroidJUnit4::class)
class E2eRotationDeviceTest {

    @get:Rule(order = 0)
    val artifacts = FailureArtifactsRule()

    @get:Rule(order = 1)
    val compose = createEmptyComposeRule()

    private lateinit var harness: E2eHarness
    private var main: ActivityScenario<MainActivity>? = null
    private var panel: ActivityScenario<AssistActivity>? = null

    private fun str(id: Int) = targetContext.getString(id)

    @Before
    fun setUp() {
        grantRuntimePermissions()
        wakeAndUnlock()
        harness = E2eHarness()
    }

    @After
    fun tearDown() {
        runCatching { AssistantService.stop(targetContext) }
        runCatching { main?.close() }
        runCatching { panel?.close() }
        harness.close()
    }

    private fun waitText(text: String, timeoutMs: Long = 30_000, substring: Boolean = false) {
        compose.waitUntil(timeoutMs) {
            runCatching {
                compose.onAllNodesWithText(text, substring = substring, useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty()
            }.getOrDefault(false)
        }
    }

    private fun resumed(): android.app.Activity? {
        var found: android.app.Activity? = null
        InstrumentationRegistry.getInstrumentation().runOnMainSync {
            found = ActivityLifecycleMonitorRegistry.getInstance().getActivitiesInStage(Stage.RESUMED).firstOrNull()
        }
        return found
    }

    /** Começa em retrato, como no uso normal (a rotação do teste é que leva à paisagem). */
    private fun startPortrait(): ActivityScenario<MainActivity> {
        val scenario = ActivityScenario.launch(MainActivity::class.java)
        var orientation = 0
        scenario.onActivity { orientation = it.resources.configuration.orientation }
        if (orientation != android.content.res.Configuration.ORIENTATION_PORTRAIT) {
            rotate(scenario, ActivityInfo.SCREEN_ORIENTATION_PORTRAIT)
        }
        return scenario
    }

    /** Rotação de verdade (mudança de orientação), não só `recreate()`; espera a Activity nova. */
    private fun rotate(scenario: ActivityScenario<*>, orientation: Int) {
        var before: android.app.Activity? = null
        scenario.onActivity {
            before = it
            it.requestedOrientation = orientation
        }
        val end = System.currentTimeMillis() + 15_000
        while (System.currentTimeMillis() < end) {
            val now = resumed()
            if (now != null && now !== before) break
            Thread.sleep(100)
        }
        assertTrue("a Activity não foi recriada pela rotação", resumed().let { it != null && it !== before })
        compose.waitForIdle()
    }

    /** U-06: girar a tela principal mantém conversa, rascunho do campo e não repete o pedido ao LLM. */
    @Test
    fun u06_rotacaoMantemConversaERascunho() {
        main = startPortrait()
        harness.llm.enqueueSse("Resposta ", "antes de girar.")
        waitText(str(R.string.assistant_start_listening))
        compose.onNode(hasSetTextAction()).performTextInput("oi assistente")
        compose.onNodeWithContentDescription(str(R.string.assistant_send)).performClick()
        // Em retrato, com o teclado aberto, os controles ocupam a altura da conversa: fecha o teclado.
        Espresso.closeSoftKeyboard()
        waitText("Resposta antes de girar.", timeoutMs = 60_000, substring = true)
        harness.awaitState(15_000) { !it.isTurnActive }
        compose.onNode(hasSetTextAction()).performTextInput("rascunho não enviado")

        rotate(main!!, ActivityInfo.SCREEN_ORIENTATION_LANDSCAPE)

        waitText("Resposta antes de girar.", substring = true)
        waitText("oi assistente", substring = true)
        waitText("rascunho não enviado", substring = true)
        // Na tela de verdade, não só na árvore: deitado, a conversa sumia atrás dos controles.
        compose.onNodeWithText("Resposta antes de girar.", substring = true, useUnmergedTree = true).assertIsDisplayed()
        compose.onNodeWithText("rascunho não enviado", substring = true, useUnmergedTree = true).assertIsDisplayed()
        Thread.sleep(1_000)
        assertEquals("rotação não reenvia o turno", 1, harness.llm.requestCount)

        rotate(main!!, ActivityInfo.SCREEN_ORIENTATION_PORTRAIT)
        waitText("rascunho não enviado", substring = true)
        assertEquals(1, harness.llm.requestCount)
    }

    /** U-07: girar em Configurações fica em Configurações e mantém o que foi digitado e não salvo. */
    @Test
    fun u07_rotacaoEmConfiguracoesMantemRascunho() {
        main = startPortrait()
        waitText(str(R.string.assistant_start_listening))
        compose.onNodeWithContentDescription(str(R.string.action_open_settings)).performClick()
        waitText(str(R.string.settings_title))
        // O rótulo do LumeTextField fica fora do nó editável: acha o campo pelo valor carregado (ou pela
        // dica, vazio). Nada é salvo: o teste só digita.
        val saved = runBlocking { AppContainer.get(targetContext).settingsRepository.read() }
        val baseUrlField = if (saved.baseUrl.isEmpty()) {
            hasSetTextAction() and hasText(str(R.string.settings_base_url_hint))
        } else {
            hasSetTextAction() and hasText(saved.baseUrl)
        }
        compose.waitUntil(10_000) { compose.onAllNodes(baseUrlField).fetchSemanticsNodes().isNotEmpty() }
        compose.onAllNodes(baseUrlField).onFirst().performScrollTo().performTextReplacement("https://rascunho.exemplo.com/v1")
        val baseUrl = hasSetTextAction() and hasText("https://rascunho.exemplo.com/v1")
        val model = hasSetTextAction() and hasText("modelo-rascunho")
        val modelField = hasSetTextAction() and hasText(saved.model.ifBlank { AgentSettings.DEFAULT_UNLOCKED_MODEL })
        compose.onAllNodes(modelField).onFirst().performScrollTo().performTextReplacement("modelo-rascunho")

        rotate(main!!, ActivityInfo.SCREEN_ORIENTATION_LANDSCAPE)

        waitText(str(R.string.settings_title))
        compose.onNode(baseUrl).performScrollTo()
        compose.onNode(model).performScrollTo()

        main!!.recreate() // tema/idioma: mesma recriação, sem mudar a orientação
        waitText(str(R.string.settings_title))
        compose.onNode(baseUrl).performScrollTo()
        compose.onNode(model).performScrollTo()
    }

    /** U-08: girar o painel da invocação não invoca de novo nem reabre o microfone. */
    @Test
    fun u08_rotacaoDoPainelNaoRefazAInvocacao() {
        panel = ActivityScenario.launch(AssistActivity.intent(targetContext, AssistActivity.SOURCE_SYSTEM))
        harness.awaitState(180_000) { it is AssistantState.Capturing }
        val opens = harness.mic.opens

        rotate(panel!!, ActivityInfo.SCREEN_ORIENTATION_LANDSCAPE)

        Thread.sleep(1_000)
        assertEquals("microfone não reabriu", opens, harness.mic.opens)
        // Entradas em Capturing (Capturing(false) → Capturing(true) é a mesma captura).
        val captures = synchronized(harness.states) {
            harness.states.zipWithNext().count { (a, b) -> b is AssistantState.Capturing && a !is AssistantState.Capturing } +
                if (harness.states.firstOrNull() is AssistantState.Capturing) 1 else 0
        }
        assertEquals("uma captura só", 1, captures)
        assertEquals("nada foi ao LLM", 0, harness.llm.requestCount)
    }
}
