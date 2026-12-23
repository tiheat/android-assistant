package com.tiago.androidassistant.ui

import com.tiago.androidassistant.e2e.Full
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertHasClickAction
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipe
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.tiago.androidassistant.core.AssistantState
import com.tiago.androidassistant.ui.assistant.AssistantActions
import com.tiago.androidassistant.ui.assistant.AssistantContent
import com.tiago.androidassistant.ui.assistant.AssistantUiState
import com.tiago.androidassistant.ui.designsystem.LumePanelTags
import com.tiago.androidassistant.ui.designsystem.LumeTheme
import com.tiago.androidassistant.voice.AssistPanel
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/** Semântica/acessibilidade do Lume v2 (P2-10): região viva do estado, scrim e folha do painel. */
@Full
@RunWith(AndroidJUnit4::class)
class LumeSemanticsDeviceTest {

    @get:Rule
    val compose = createComposeRule()

    private val politeLiveRegion = SemanticsMatcher.expectValue(SemanticsProperties.LiveRegion, LiveRegionMode.Polite)

    @Test
    fun estadoDaTelaPrincipalEAnunciadoComoRegiaoViva() {
        compose.setContent {
            LumeTheme(reducedMotion = true) {
                AssistantContent(AssistantUiState(status = AssistantState.Listening, configured = true), ignoringBattery = true, actions = AssistantActions())
            }
        }
        compose.onAllNodes(politeLiveRegion).assertCountEquals(1)
        compose.onNodeWithText("Tô te esperando!", substring = true, useUnmergedTree = true).assertExists()
        // Sem título "Assistente" no topo.
        compose.onAllNodesWithText("Assistente").assertCountEquals(0)
    }

    @Test
    fun painelTemSoAbrirEFecharEScrimFechaComRotulo() {
        var dismissed = 0
        var opened = 0
        compose.setContent {
            LumeTheme(reducedMotion = true) {
                AssistPanel(
                    ui = AssistantUiState(status = AssistantState.Speaking),
                    since = 0L,
                    onDismissStart = { dismissed++ },
                    onDismissed = {},
                    onOpen = { opened++ },
                )
            }
        }
        compose.onNodeWithText("Abrir").assertHasClickAction()
        compose.onNodeWithText("Fechar").assertHasClickAction()
        compose.onAllNodesWithText("Cancelar").assertCountEquals(0)
        compose.onAllNodesWithText("Falar de novo").assertCountEquals(0)
        compose.onAllNodes(politeLiveRegion).assertCountEquals(1)

        val scrim = compose.onNodeWithTag(LumePanelTags.SCRIM).fetchSemanticsNode()
        assertEquals(Role.Button, scrim.config[SemanticsProperties.Role])
        assertEquals("Fechar o painel", scrim.config[SemanticsActions.OnClick].label)
        // A folha não tem ação de clique própria (só consome o toque).
        assertTrue(SemanticsActions.OnClick !in compose.onNodeWithTag(LumePanelTags.SHEET).fetchSemanticsNode().config)

        compose.onNodeWithTag(LumePanelTags.SCRIM).performSemanticsAction(SemanticsActions.OnClick)
        compose.waitForIdle()
        assertEquals(1, dismissed)
        assertEquals(0, opened)
    }

    @Test
    fun arrastarParaCimaAbreEAcaoAcessivelEquivale() {
        var opened = 0
        compose.setContent {
            LumeTheme(reducedMotion = true) {
                AssistPanel(
                    ui = AssistantUiState(status = AssistantState.Capturing()),
                    since = 0L,
                    onDismissStart = {},
                    onDismissed = {},
                    onOpen = { opened++ },
                )
            }
        }
        val handle = compose.onNodeWithTag(LumePanelTags.DRAG_HANDLE)
        val actions = handle.fetchSemanticsNode().config[SemanticsActions.CustomActions]
        assertEquals(listOf("Abrir o app"), actions.map { it.label })
        // Arraste de 300 dp no topo da folha: passa do limite de 96 dp.
        handle.performTouchInput { swipe(center, Offset(center.x, center.y - 300.dp.toPx()), durationMillis = 300) }
        compose.waitUntil(3_000) { opened == 1 }
    }

    @Test
    fun botaoFecharCancelaComoTocarFora() {
        var dismissed = 0
        compose.setContent {
            LumeTheme(reducedMotion = true) {
                AssistPanel(AssistantUiState(status = AssistantState.Thinking), 0L, { dismissed++ }, {}, {})
            }
        }
        compose.onNodeWithText("Fechar").performClick()
        compose.waitUntil(3_000) { dismissed == 1 }
    }
}
