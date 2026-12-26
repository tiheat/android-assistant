package com.tiago.androidassistant.ui

import com.tiago.androidassistant.e2e.Full
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertHasClickAction
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.tiago.androidassistant.audio.stt.FallbackSpeechRecognizer
import com.tiago.androidassistant.core.AssistantState
import com.tiago.androidassistant.data.SttMode
import com.tiago.androidassistant.ui.assistant.AssistantActions
import com.tiago.androidassistant.ui.assistant.AssistantContent
import com.tiago.androidassistant.ui.assistant.AssistantUiState
import com.tiago.androidassistant.ui.designsystem.LumeTheme
import com.tiago.androidassistant.ui.settings.TranscriptionCard
import com.tiago.androidassistant.ui.settings.TranscriptionForm
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/** Cartão *Transcrição da fala* no padrão Lume: troca de motor, aviso de privacidade e ações. */
@Full
@RunWith(AndroidJUnit4::class)
class TranscriptionCardDeviceTest {

    @get:Rule
    val compose = createComposeRule()

    @Test
    fun noAparelhoNaoMostraModeloNemTesteETrocarParaLiteLlmMostraAvisoEAcoes() {
        var tests = 0
        compose.setContent {
            var form by remember { mutableStateOf(TranscriptionForm(mode = SttMode.ON_DEVICE)) }
            LumeTheme(reducedMotion = true) {
                TranscriptionCard(
                    form = form,
                    onMode = { form = form.copy(mode = it) },
                    onTest = { tests++ },
                    modelField = { androidx.compose.material3.Text("campo-do-modelo") },
                )
            }
        }
        compose.onAllNodesWithText("Testar transcrição").assertCountEquals(0)
        compose.onAllNodesWithText("O áudio sai do celular").assertCountEquals(0)
        compose.onAllNodesWithText("campo-do-modelo").assertCountEquals(0)

        compose.onNodeWithText("LiteLLM").performClick()
        compose.onNodeWithText("O áudio sai do celular", useUnmergedTree = true).assertExists()
        // O modelo vem do seletor (campo da página); o Salvar é o do rodapé da página Voz.
        compose.onNodeWithText("campo-do-modelo").assertExists()
        compose.onAllNodesWithText("Salvar").assertCountEquals(0)
        compose.onNodeWithText("Testar transcrição").assertHasClickAction().performClick()
        compose.waitForIdle()
        assertEquals(1, tests)
    }

    @Test
    fun testandoMostraRotuloEDesabilitaAsAcoes() {
        compose.setContent {
            LumeTheme(reducedMotion = true) {
                TranscriptionCard(
                    form = TranscriptionForm(mode = SttMode.LITELLM, busy = true, testing = true),
                    onMode = {}, onTest = {},
                )
            }
        }
        compose.onNodeWithText("Testando…").assertIsNotEnabled()
    }

    @Test
    fun avisoDeReservaDoWhisperApareceNaTelaPrincipalSemDetalheTecnico() {
        compose.setContent {
            LumeTheme(reducedMotion = true) {
                AssistantContent(
                    AssistantUiState(
                        status = AssistantState.Listening,
                        configured = true,
                        notice = FallbackSpeechRecognizer.FALLBACK_NOTICE,
                    ),
                    ignoringBattery = true,
                    actions = AssistantActions(),
                )
            }
        }
        compose.onNodeWithText("Servidor de transcrição indisponível; usei a do aparelho.").assertExists()
        compose.onAllNodesWithText("HTTP", substring = true).assertCountEquals(0)
        compose.onAllNodesWithText("http://", substring = true).assertCountEquals(0)
    }
}
