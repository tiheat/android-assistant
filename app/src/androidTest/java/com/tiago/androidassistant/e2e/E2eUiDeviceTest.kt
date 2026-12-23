package com.tiago.androidassistant.e2e

import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.tiago.androidassistant.MainActivity
import com.tiago.androidassistant.R
import com.tiago.androidassistant.audio.targetContext
import com.tiago.androidassistant.core.AssistantState
import com.tiago.androidassistant.service.AssistantService
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Tela principal real ([MainActivity], ViewModel, serviço) com Compose UI Test: iniciar/parar a
 * escuta pelo botão, mandar texto e ver a resposta do LLM fake na tela, e recriar a Activity
 * (rotação/troca de configuração do sistema) sem perder a escuta. Microfone/TTS fakes e LLM no
 * [FakeLlmServer] via hook debug-only, instalados **antes** de abrir a tela.
 */
@Full
@RunWith(AndroidJUnit4::class)
class E2eUiDeviceTest {

    @get:Rule(order = 0)
    val artifacts = FailureArtifactsRule()

    @get:Rule(order = 1)
    val compose = createEmptyComposeRule()

    private lateinit var harness: E2eHarness
    private var scenario: ActivityScenario<MainActivity>? = null

    private fun str(id: Int) = targetContext.getString(id)

    @Before
    fun setUp() {
        grantRuntimePermissions()
        wakeAndUnlock()
        harness = E2eHarness()
        scenario = ActivityScenario.launch(MainActivity::class.java)
    }

    @After
    fun tearDown() {
        runCatching { AssistantService.stop(targetContext) }
        scenario?.close()
        harness.close()
    }

    private fun waitText(text: String, timeoutMs: Long = 30_000, substring: Boolean = false) {
        // Com a splash (ADR 0021) a hierarquia do Compose só existe depois do primeiro frame: o
        // "No compose hierarchies found" dos primeiros instantes é espera, não falha.
        compose.waitUntil(timeoutMs) {
            runCatching {
                compose.onAllNodesWithText(text, substring = substring, useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty()
            }.getOrDefault(false)
        }
    }

    /** U-01: abrir o app com permissão, iniciar a escuta pelo botão, ver "ouvindo" e parar. */
    @Smoke
    @Test
    fun u01_iniciarEPararEscutaPelaTela() {
        waitText(str(R.string.assistant_start_listening))
        compose.onNodeWithText(str(R.string.assistant_start_listening)).performClick()
        harness.awaitState(180_000) { it == AssistantState.Listening }
        waitText(str(R.string.assistant_stop_listening))
        waitText("Tô te esperando", substring = true)
        compose.onNodeWithText(str(R.string.assistant_stop_listening)).performClick()
        harness.awaitState(15_000) { it == AssistantState.Stopped }
        waitText(str(R.string.assistant_start_listening))
    }

    /** U-02: comando digitado vai ao LLM e a resposta aparece na conversa da tela. */
    @Test
    fun u02_textoDigitadoMostraARespostaNaTela() {
        harness.llm.enqueueSse("Resposta ", "na tela.")
        waitText(str(R.string.assistant_start_listening))
        compose.onNode(hasSetTextAction()).performTextInput("oi assistente")
        compose.onNodeWithContentDescription(str(R.string.assistant_send)).performClick()
        waitText("Resposta na tela.", timeoutMs = 60_000, substring = true)
        waitText("oi assistente", substring = true)
        assertEquals(1, harness.llm.requestCount)
    }

    /** U-03: recriar a Activity (rotação/tema/idioma) com a escuta ligada não para nem reabre o microfone. */
    @Test
    fun u03_recriarActivityMantemAEscuta() {
        waitText(str(R.string.assistant_start_listening))
        compose.onNodeWithText(str(R.string.assistant_start_listening)).performClick()
        harness.awaitState(180_000) { it == AssistantState.Listening }
        val opens = harness.mic.opens
        scenario!!.recreate()
        waitText(str(R.string.assistant_stop_listening))
        Thread.sleep(1_000)
        assertEquals(AssistantState.Listening, harness.controller.state.value)
        assertEquals("microfone não reabriu", opens, harness.mic.opens)
    }
}
