package com.tiago.androidassistant.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.tiago.androidassistant.R
import com.tiago.androidassistant.audio.targetContext
import com.tiago.androidassistant.core.AssistantState
import com.tiago.androidassistant.core.ConversationMessage
import com.tiago.androidassistant.core.MessageRole
import com.tiago.androidassistant.e2e.Full
import com.tiago.androidassistant.ui.assistant.AssistantActions
import com.tiago.androidassistant.ui.assistant.AssistantContent
import com.tiago.androidassistant.ui.assistant.AssistantUiState
import com.tiago.androidassistant.ui.designsystem.LumeTheme
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Layout da principal por altura disponível (ADR 0032, issue #83), com a tela de verdade num
 * tamanho fixo: teclado aberto em celular (pouca altura) esconde avisos/botões e em
 * tablet (altura folgada) mantém; deitado, conversa e campo ficam na mesma coluna, o Lume na outra;
 * com conversa, o selo "Ouvindo 'Hey Jarvis'" sai e o estado segue na descrição do orbe.
 */
@Full
@RunWith(AndroidJUnit4::class)
class AssistantLayoutDeviceTest {

    @get:Rule
    val compose = createComposeRule()

    private fun str(id: Int, vararg args: Any) = targetContext.getString(id, *args)

    private val chat = listOf(
        ConversationMessage(1, MessageRole.USER, "Que horas são em Tóquio?"),
        ConversationMessage(2, MessageRole.ASSISTANT, "Agora em Tóquio são 21h42."),
    )

    private var state by mutableStateOf<AssistantUiState?>(null)

    /**
     * Tela num tamanho fixo. As barras do sistema (~70 dp no emulador) saem da altura útil: 600 dp
     * dão ~530 dp livres (celular com teclado), 900 dp dão ~830 dp (tablet com teclado).
     */
    private fun render(width: Dp, height: Dp, ui: AssistantUiState, typing: Boolean) {
        state = ui
        compose.setContent {
            LumeTheme(reducedMotion = true) {
                Box(Modifier.requiredSize(width, height)) {
                    state?.let { AssistantContent(it, ignoringBattery = false, actions = AssistantActions(), typing = typing) }
                }
            }
        }
        compose.waitForIdle()
    }

    private val listening = AssistantUiState(status = AssistantState.Listening, configured = true, alwaysListening = true, messages = chat)

    private val speaking = listening.copy(status = AssistantState.Speaking)

    /** U-09: celular com teclado (~530 dp livres, abaixo de 600 dp): só conversa, estado e campo. */
    @Test
    fun u09_tecladoComPoucaAlturaEscondeAvisosEBotoes() {
        render(360.dp, 600.dp, speaking, typing = true)
        compose.onAllNodesWithText(str(R.string.assistant_battery_warning)).assertCountEquals(0)
        compose.onAllNodesWithText(str(R.string.assistant_cancel)).assertCountEquals(0)
        compose.onNode(hasSetTextAction()).assertExists()
        compose.onNodeWithText("21h42", substring = true).assertExists()
    }

    /** U-10: tablet/janela alta com teclado (~830 dp livres, acima de 600 dp): avisos e botões ficam. */
    @Test
    fun u10_tecladoComAlturaFolgadaMantemAvisosEBotoes() {
        render(800.dp, 900.dp, speaking, typing = true)
        compose.onNodeWithText(str(R.string.assistant_battery_warning)).assertExists()
        compose.onNodeWithText(str(R.string.assistant_cancel)).assertExists()
    }

    /**
     * U-13 (issue #95): a principal não tem mais "Sempre ouvindo" nem "Parar escuta" (ficam em
     * Configurações › Sistema e permissões). Ouvindo, sem botão; parada, só "Iniciar escuta".
     */
    @Test
    fun u13_principalSemSempreOuvindoNemPararEscuta() {
        render(360.dp, 800.dp, listening.copy(messages = emptyList()), typing = false)
        compose.onAllNodesWithText("Sempre ouvindo").assertCountEquals(0)
        compose.onAllNodesWithText("Parar escuta", substring = true).assertCountEquals(0)
        compose.onAllNodesWithText(str(R.string.assistant_start_listening)).assertCountEquals(0)

        state = AssistantUiState(status = AssistantState.Stopped, configured = true)
        compose.waitForIdle()
        compose.onNodeWithText(str(R.string.assistant_start_listening)).assertExists()
        compose.onAllNodesWithText("Sempre ouvindo").assertCountEquals(0)
    }

    /** U-11: deitado, conversa e campo na mesma coluna (direita); Lume e avisos na outra, acima dos botões. */
    @Test
    fun u11_deitadoCampoJuntoDaConversaEAvisosAbaixoDoLume() {
        render(800.dp, 360.dp, listening.copy(status = AssistantState.Thinking), typing = false)
        // A caixa de 800 dp passa da largura do emulador em retrato: posição + tamanho (sem o recorte
        // da tela, que zera boundsInRoot fora dela).
        fun rect(node: SemanticsNodeInteraction): Rect {
            val n = node.fetchSemanticsNode()
            return Rect(n.positionInRoot, Size(n.size.width.toFloat(), n.size.height.toFloat()))
        }
        val field = rect(compose.onNode(hasSetTextAction()))
        val message = rect(compose.onNodeWithText("21h42", substring = true, useUnmergedTree = true))
        val chip = rect(compose.onNodeWithText(str(R.string.assistant_status_thinking), useUnmergedTree = true))
        val notice = rect(compose.onNodeWithText(str(R.string.assistant_battery_warning), useUnmergedTree = true))
        assertTrue("conversa na coluna do campo (à direita do Lume): $message x $chip", message.left >= chip.right && field.left >= chip.right)
        assertTrue("campo abaixo da conversa", field.top >= message.bottom)
        assertTrue("Lume na outra coluna: $chip x $field", chip.right <= field.left)
        assertTrue("aviso abaixo do Lume: $notice x $chip x $field", notice.top >= chip.bottom && notice.right <= field.left)
    }

    /** U-12: com conversa, ouvindo a wake word não mostra o selo; o orbe anuncia o estado. Pensando mostra. */
    @Test
    fun u12_comConversaSeloOuvindoSaiEOutrosEstadosFicam() {
        render(360.dp, 800.dp, listening, typing = false)
        val listeningChip = str(R.string.assistant_status_listening)
        compose.onAllNodesWithText(listeningChip).assertCountEquals(0)
        compose.onAllNodesWithContentDescription(str(R.string.assistant_orb_description, listeningChip), useUnmergedTree = true)
            .assertCountEquals(1)

        state = listening.copy(status = AssistantState.Thinking)
        compose.waitForIdle()
        compose.onNodeWithText(str(R.string.assistant_status_thinking), useUnmergedTree = true).assertExists()
    }

    /** Sem conversa, o selo de espera continua (estado vazio). */
    @Test
    fun u12_semConversaSeloOuvindoContinua() {
        render(360.dp, 800.dp, listening.copy(messages = emptyList()), typing = false)
        compose.onNodeWithText(str(R.string.assistant_status_listening), useUnmergedTree = true).assertExists()
    }
}
