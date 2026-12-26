package com.tiago.androidassistant.ui

import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.tiago.androidassistant.core.AssistantState
import com.tiago.androidassistant.e2e.Full
import com.tiago.androidassistant.ui.assistant.AssistantActions
import com.tiago.androidassistant.ui.assistant.AssistantContent
import com.tiago.androidassistant.ui.assistant.AssistantUiState
import com.tiago.androidassistant.ui.designsystem.LumeTheme
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * V-16 (issue #98): a fala (wake word ou microfone, a mesma [AssistantUiState]) aparece no composer:
 * hint "Transcrevendo…" sem texto, fala transcrita no campo, botão "ouvindo" (sem segundo envio).
 */
@Full
@RunWith(AndroidJUnit4::class)
class ComposerFalaDeviceTest {

    @get:Rule
    val compose = createComposeRule()

    private fun show(ui: AssistantUiState, actions: AssistantActions = AssistantActions()) = compose.setContent {
        LumeTheme(reducedMotion = true) { AssistantContent(ui, ignoringBattery = true, actions = actions) }
    }

    @Test
    fun v16_transcrevendoSemTextoMostraOHintTranscrevendo() {
        show(AssistantUiState(status = AssistantState.Transcribing, configured = true))
        compose.onNodeWithText("Transcrevendo…").assertExists()
        compose.onAllNodesWithText("Digite uma mensagem…").assertCountEquals(0)
        compose.onNodeWithContentDescription("Ouvindo. Toque para cancelar").assertExists()
    }

    @Test
    fun v16_falaTranscritaEscritaNoCampoSemBotaoEnviarNemSegundoEnvio() {
        var sends = 0
        var cancels = 0
        show(
            AssistantUiState(status = AssistantState.Transcribing, configured = true, voiceDraft = "Acende a luz da sala"),
            AssistantActions(onSend = { sends++ }, onCancel = { cancels++ }),
        )
        compose.onNodeWithText("Acende a luz da sala").assertExists()
        compose.onAllNodesWithText("Transcrevendo…").assertCountEquals(0)
        compose.onAllNodesWithText("Enviar").assertCountEquals(0)
        compose.onNodeWithContentDescription("Ouvindo. Toque para cancelar").performClick()
        assertEquals(0, sends)
        assertEquals(1, cancels)
    }

    @Test
    fun v16_textoDigitadoSegueComOHintENoSeuProprioEnvio() {
        show(AssistantUiState(status = AssistantState.Listening, configured = true))
        compose.onNodeWithText("Digite uma mensagem…").assertExists()
        compose.onAllNodesWithText("Transcrevendo…").assertCountEquals(0)
    }
}
