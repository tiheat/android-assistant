package com.tiago.androidassistant.ui.assistant

import com.tiago.androidassistant.R
import com.tiago.androidassistant.core.AssistantController
import com.tiago.androidassistant.core.AssistantState
import com.tiago.androidassistant.core.isAvailable
import com.tiago.androidassistant.core.isTurnActive
import com.tiago.androidassistant.core.ConversationMessage
import com.tiago.androidassistant.core.MessageRole
import com.tiago.androidassistant.ui.designsystem.LumeComposerButton
import com.tiago.androidassistant.ui.designsystem.LumeOrbPhase
import com.tiago.androidassistant.core.MessageKind
import com.tiago.androidassistant.core.ToolActivity
import com.tiago.androidassistant.core.ToolActivityState
import com.tiago.androidassistant.ui.designsystem.LumeActionState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AssistantPresentationTest {

    private val allStates = listOf(
        AssistantState.Stopped,
        AssistantState.Preparing(null),
        AssistantState.Preparing(0.4f),
        AssistantState.Listening,
        AssistantState.Capturing(),
        AssistantState.Capturing(speechDetected = true),
        AssistantState.Transcribing,
        AssistantState.Thinking,
        AssistantState.Speaking,
        AssistantState.SpeakingListening,
        AssistantState.Confirming(),
        AssistantState.Error("falha"),
    )

    @Test
    fun `cada estado tem carinha propria`() {
        assertEquals(LumeOrbPhase.IDLE, AssistantPresentation.phase(AssistantState.Stopped))
        assertEquals(LumeOrbPhase.DOWNLOAD, AssistantPresentation.phase(AssistantState.Preparing(0.1f)))
        assertEquals(LumeOrbPhase.LISTEN, AssistantPresentation.phase(AssistantState.Listening))
        assertEquals(LumeOrbPhase.CAPTURE, AssistantPresentation.phase(AssistantState.Capturing()))
        assertEquals(LumeOrbPhase.TRANSCRIBE, AssistantPresentation.phase(AssistantState.Transcribing))
        assertEquals(LumeOrbPhase.THINK, AssistantPresentation.phase(AssistantState.Thinking))
        assertEquals(LumeOrbPhase.SPEAK, AssistantPresentation.phase(AssistantState.Speaking))
        assertEquals(LumeOrbPhase.ERROR, AssistantPresentation.phase(AssistantState.Error("x")))
        assertEquals(LumeOrbPhase.DENIED, AssistantPresentation.phase(AssistantState.Stopped, micDenied = true))
        // Com sessão ativa, a permissão já foi concedida: segue o loop.
        assertEquals(LumeOrbPhase.LISTEN, AssistantPresentation.phase(AssistantState.Listening, micDenied = true))
    }

    @Test
    fun `copy de erro e permissao usa a variante A`() {
        assertEquals(R.string.assistant_title_error, AssistantPresentation.hero(AssistantState.Error("x")).title)
        assertEquals(R.string.assistant_title_denied, AssistantPresentation.hero(AssistantState.Stopped, micDenied = true).title)
        assertEquals(R.string.assistant_status_denied, AssistantPresentation.hero(AssistantState.Stopped, micDenied = true).chip)
        assertEquals(
            ErrorCopy(R.string.assistant_error_models_title, R.string.assistant_error_models_body),
            AssistantPresentation.sessionError("Falha ao baixar modelo: timeout"),
        )
        assertEquals(
            ErrorCopy(R.string.assistant_error_mic_title, R.string.assistant_error_mic_body),
            AssistantPresentation.sessionError("AudioRecord não inicializou"),
        )
    }

    @Test
    fun `download mostra progresso e carregamento nao`() {
        assertEquals(R.string.assistant_status_downloading, AssistantPresentation.hero(AssistantState.Preparing(0.4f)).chip)
        assertEquals(R.string.assistant_status_loading, AssistantPresentation.hero(AssistantState.Preparing(null)).chip)
    }

    @Test
    fun `selo com ondas so nas fases ativas`() {
        for (state in allStates) {
            val copy = AssistantPresentation.hero(state)
            assertEquals(state.toString(), AssistantPresentation.phase(state).isActive, copy.waves)
        }
    }

    @Test
    fun `selo Experimental so na espera da wake word oi Lume`() {
        assertTrue(AssistantPresentation.hero(AssistantState.Listening).experimentalWake)
        listOf(AssistantState.Stopped, AssistantState.Thinking, AssistantState.Speaking, AssistantState.Transcribing).forEach {
            assertFalse("$it", AssistantPresentation.hero(it).experimentalWake)
        }
    }

    @Test
    fun `acoes da base por estado`() {
        assertEquals(listOf(MainAction.START), AssistantPresentation.actions(AssistantState.Stopped))
        assertEquals(listOf(MainAction.RETRY), AssistantPresentation.actions(AssistantState.Error("x")))
        assertEquals(listOf(MainAction.STOP), AssistantPresentation.actions(AssistantState.Listening))
        assertEquals(listOf(MainAction.STOP), AssistantPresentation.actions(AssistantState.Preparing(null)))
        // Issue #94: a base nunca repete Parar/Cancelar do turno; só parar a escuta.
        for (state in listOf(AssistantState.Speaking, AssistantState.Thinking, AssistantState.SpeakingListening, AssistantState.Capturing(), AssistantState.Transcribing, AssistantState.Confirming())) {
            assertEquals(state.toString(), listOf(MainAction.STOP), AssistantPresentation.actions(state))
        }
    }

    @Test
    fun `botao do composer - Enviar com texto, senao Parar, ouvindo ou microfone`() {
        for (state in allStates) {
            assertEquals("texto digitado: $state", LumeComposerButton.SEND, AssistantPresentation.composerButton(state, hasText = true))
            val expected = when {
                state == AssistantState.Thinking || state == AssistantState.Speaking || state == AssistantState.SpeakingListening -> LumeComposerButton.STOP
                state is AssistantState.Capturing || state == AssistantState.Transcribing || state is AssistantState.Confirming -> LumeComposerButton.LISTENING
                else -> LumeComposerButton.VOICE
            }
            assertEquals(state.toString(), expected, AssistantPresentation.composerButton(state, hasText = false))
            // Parar também na notificação nos mesmos estados.
            assertEquals(state.toString(), expected == LumeComposerButton.STOP, AssistantPresentation.turnAction(state) == MainAction.STOP_REPLY)
            assertTrue("envio aceito em $state (interrompe o turno)", AssistantPresentation.canSend(state))
        }
        assertEquals(R.string.assistant_voice_command, AssistantPresentation.composerButtonDescription(LumeComposerButton.VOICE))
        assertEquals(R.string.assistant_listening_cancel, AssistantPresentation.composerButtonDescription(LumeComposerButton.LISTENING))
        assertEquals(R.string.assistant_stop_reply_description, AssistantPresentation.composerButtonDescription(LumeComposerButton.STOP))
        assertEquals(R.string.assistant_send, AssistantPresentation.composerButtonDescription(LumeComposerButton.SEND))
        assertEquals(null, AssistantPresentation.turnAction(AssistantState.Listening))
        assertEquals(null, AssistantPresentation.turnAction(AssistantState.Stopped))
    }

    @Test
    fun `orelhas aparecem so quando o Lume esta disponivel para ouvir ou receber mensagem`() {
        val withEars = setOf<AssistantState>(
            AssistantState.Listening,
            AssistantState.SpeakingListening,
            AssistantState.Capturing(),
            AssistantState.Capturing(speechDetected = true),
            AssistantState.Confirming(),
        )
        for (state in allStates) assertEquals(state.toString(), state in withEars, AssistantPresentation.ears(state))
        assertFalse("sem permissão, sem orelhas", AssistantPresentation.ears(AssistantState.Listening, micDenied = true))
        // A fala com a escuta liberada é SPEAK com orelhas; o padrão da fase continua sem.
        assertEquals(LumeOrbPhase.SPEAK, AssistantPresentation.phase(AssistantState.SpeakingListening))
        assertFalse(LumeOrbPhase.SPEAK.hasEars)
        // Nos estados de sempre, a regra coincide com o padrão da fase do DS.
        for (state in allStates - AssistantState.SpeakingListening) {
            assertEquals(state.toString(), AssistantPresentation.phase(state).hasEars, AssistantPresentation.ears(state))
        }
    }

    @Test
    fun `falando com a escuta liberada tem texto e ondas de escuta`() {
        val hero = AssistantPresentation.hero(AssistantState.SpeakingListening)
        assertEquals(R.string.assistant_hint_speaking_listening, hero.body)
        assertTrue(hero.wavesMoving)
        assertFalse(AssistantPresentation.hero(AssistantState.Speaking).wavesMoving)
        assertEquals(PanelPhase.SPEAKING, AssistPanelPresentation.phase(AssistantState.SpeakingListening, notice = null))
        val panel = AssistPanelPresentation.header(PanelPhase.SPEAKING, AssistantState.SpeakingListening)
        assertEquals(R.string.assist_hint_speaking_listening, panel.hint)
        assertTrue(panel.ears)
        assertFalse(AssistPanelPresentation.header(PanelPhase.SPEAKING, AssistantState.Speaking).ears)
        assertTrue(AssistPanelPresentation.header(PanelPhase.LISTENING, AssistantState.Listening).ears)
        assertFalse(AssistPanelPresentation.header(PanelPhase.THINKING, AssistantState.Thinking).ears)
        assertFalse("erro do painel sem orelhas", AssistPanelPresentation.header(PanelPhase.ERROR, AssistantState.Listening).ears)
    }

    @Test
    fun `cartao sempre ouvindo e envio de texto`() {
        assertTrue(AssistantPresentation.showAlwaysListening(AssistantState.Listening, micDenied = false))
        assertFalse(AssistantPresentation.showAlwaysListening(AssistantState.Thinking, micDenied = false))
        assertFalse(AssistantPresentation.showAlwaysListening(AssistantState.Stopped, micDenied = true))
        assertTrue(AssistantPresentation.canSend(AssistantState.Error("x")))
        assertTrue("texto durante a fala interrompe", AssistantPresentation.canSend(AssistantState.Speaking))
    }

    @Test
    fun `fases do painel`() {
        assertEquals(PanelPhase.LISTENING, AssistPanelPresentation.phase(AssistantState.Capturing(), null))
        assertEquals(PanelPhase.TRANSCRIBING, AssistPanelPresentation.phase(AssistantState.Transcribing, null))
        assertEquals(PanelPhase.THINKING, AssistPanelPresentation.phase(AssistantState.Thinking, null))
        assertEquals(PanelPhase.SPEAKING, AssistPanelPresentation.phase(AssistantState.Speaking, null))
        assertEquals(PanelPhase.ERROR, AssistPanelPresentation.phase(AssistantState.Error("x"), null))
        assertEquals(PanelPhase.ERROR, AssistPanelPresentation.phase(AssistantState.Listening, "Erro do LLM: 502"))
        assertEquals(PanelPhase.ERROR, AssistPanelPresentation.phase(AssistantState.Stopped, null, micDenied = true))
        // Turno em curso tem prioridade sobre um aviso antigo.
        assertEquals(PanelPhase.SPEAKING, AssistPanelPresentation.phase(AssistantState.Speaking, "aviso"))
        assertEquals(PanelPhase.LISTENING, AssistPanelPresentation.phase(AssistantState.Preparing(null), null))
    }

    @Test
    fun `cabecalho do painel mostra a carinha do estado`() {
        assertEquals(LumeOrbPhase.CAPTURE, AssistPanelPresentation.header(PanelPhase.LISTENING, AssistantState.Capturing()).orb)
        assertEquals(LumeOrbPhase.DOWNLOAD, AssistPanelPresentation.header(PanelPhase.LISTENING, AssistantState.Preparing(null)).orb)
        assertEquals(LumeOrbPhase.LISTEN, AssistPanelPresentation.header(PanelPhase.LISTENING, AssistantState.Listening).orb)
        assertEquals(LumeOrbPhase.IDLE, AssistPanelPresentation.header(PanelPhase.LISTENING, AssistantState.Stopped).orb)
        assertEquals(LumeOrbPhase.THINK, AssistPanelPresentation.header(PanelPhase.THINKING, AssistantState.Thinking).orb)
        val error = AssistPanelPresentation.header(PanelPhase.ERROR, AssistantState.Listening)
        assertEquals(LumeOrbPhase.ERROR, error.orb)
        assertEquals(R.string.assist_status_error, error.chip)
        assertEquals(LumeOrbPhase.DENIED, AssistPanelPresentation.header(PanelPhase.ERROR, AssistantState.Stopped, micDenied = true).orb)
    }

    @Test
    fun `painel mostra so a troca desta invocacao`() {
        val messages = (1L..4L).map { ConversationMessage(it, MessageRole.USER, "m$it") }
        assertEquals(listOf(3L, 4L), AssistPanelPresentation.exchange(messages, since = 2L).map { it.id })
        assertTrue(AssistPanelPresentation.exchange(messages, since = Long.MAX_VALUE).isEmpty())
    }

    @Test
    fun `mini ondas do selo so se mexem enquanto ouve`() {
        for (state in allStates) {
            val moving = AssistantPresentation.hero(state).wavesMoving
            // Ouvindo = mesma disponibilidade das orelhas (inclui confirmar e falar já ouvindo).
            val expected = state.isAvailable
            assertEquals("hero $state", expected, moving)
            // Quem se mexe tem mini ondas; nunca o contrário (ponto não anima).
            if (moving) assertTrue(AssistantPresentation.hero(state).waves)
        }
        val wake = AssistPanelPresentation.header(PanelPhase.LISTENING, AssistantState.Listening)
        assertTrue(wake.wavesMoving)
        assertFalse(AssistPanelPresentation.header(PanelPhase.THINKING, AssistantState.Thinking).wavesMoving)
        assertFalse(AssistPanelPresentation.header(PanelPhase.SPEAKING, AssistantState.Speaking).wavesMoving)
    }

    @Test
    fun `confirmacao por voz aparece como escuta com texto proprio`() {
        val confirming = AssistantState.Confirming()
        assertTrue(confirming.isTurnActive)
        assertEquals(LumeOrbPhase.CAPTURE, AssistantPresentation.phase(confirming))
        assertEquals(R.string.assistant_title_confirming, AssistantPresentation.hero(confirming).title)
        assertEquals(PanelPhase.LISTENING, AssistPanelPresentation.phase(confirming, null))
        val header = AssistPanelPresentation.header(PanelPhase.LISTENING, confirming)
        assertEquals(R.string.assist_status_confirming, header.chip)
        assertTrue(header.wavesMoving)
        assertEquals(LumeComposerButton.LISTENING, AssistantPresentation.composerButton(confirming, hasText = false))
        assertEquals(MainAction.CANCEL, AssistantPresentation.turnAction(confirming))
    }

    @Test
    fun `avisos do desbloqueio viram nota e nao erro no painel`() {
        for (notice in listOf(
            AssistantController.NOTICE_UNLOCK_EXPIRED,
            AssistantController.NOTICE_UNLOCK_DISCARDED,
            AssistantController.NOTICE_UNLOCK_NOT_CONFIRMED,
        )) {
            assertEquals(notice, PanelPhase.LISTENING, AssistPanelPresentation.phase(AssistantState.Stopped, notice))
            assertTrue(AssistPanelPresentation.unlockNote(notice) != null)
        }
        assertEquals(PanelPhase.ERROR, AssistPanelPresentation.phase(AssistantState.Stopped, "Erro do LLM: x"))
        assertEquals(null, AssistPanelPresentation.unlockNote("Erro do LLM: x"))
        assertEquals(
            R.string.assist_status_awaiting_unlock,
            AssistPanelPresentation.header(PanelPhase.LISTENING, AssistantState.Stopped, awaitingUnlock = true).chip,
        )
        assertEquals(R.string.assist_status_done, AssistPanelPresentation.header(PanelPhase.LISTENING, AssistantState.Stopped).chip)
    }

    // ------------------------------------------------------------ itens do modo agêntico (issue #80)

    @Test
    fun `cada estado de acao tem texto proprio e aparencia coerente`() {
        val texts = ToolActivityState.entries.map { ConversationPresentation.statusText(it) }
        assertEquals("um texto por estado", texts.size, texts.toSet().size)
        assertEquals(LumeActionState.RUNNING, ConversationPresentation.look(ToolActivityState.RUNNING))
        assertEquals(LumeActionState.CONFIRM, ConversationPresentation.look(ToolActivityState.AWAITING_CONFIRMATION))
        assertEquals(LumeActionState.UNLOCK, ConversationPresentation.look(ToolActivityState.AWAITING_UNLOCK))
        for (state in listOf(ToolActivityState.FAILED, ToolActivityState.TIMED_OUT)) {
            assertEquals(LumeActionState.ERROR, ConversationPresentation.look(state))
        }
        for (state in listOf(ToolActivityState.DENIED, ToolActivityState.DECLINED, ToolActivityState.INTERRUPTED)) {
            assertEquals(LumeActionState.STOPPED, ConversationPresentation.look(state))
        }
        assertEquals(R.string.assistant_actions_title_one, ConversationPresentation.actionsTitle(1))
        assertEquals(R.string.assistant_actions_title_many, ConversationPresentation.actionsTitle(2))
    }

    @Test
    fun `painel bloqueado mostra falas intermediarias e cartoes so desta invocacao`() {
        val before = listOf(
            ConversationMessage(1, MessageRole.USER, "conversa antiga"),
            ConversationMessage(2, MessageRole.ASSISTANT, "Um momento, vou verificar.", kind = MessageKind.INTERIM),
            ConversationMessage(3, MessageRole.ASSISTANT, "", kind = MessageKind.ACTIONS, actions = listOf(ToolActivity("Consultar a casa", ToolActivityState.DONE))),
        )
        val now = listOf(
            ConversationMessage(4, MessageRole.USER, "acende a luz"),
            ConversationMessage(5, MessageRole.ASSISTANT, "", kind = MessageKind.ACTIONS, actions = listOf(ToolActivity("Ligar luz", ToolActivityState.AWAITING_UNLOCK))),
            ConversationMessage(6, MessageRole.ASSISTANT, "Preciso que você desbloqueie o celular para ligar luz."),
        )
        assertEquals(now, AssistPanelPresentation.exchange(before + now, since = 3L))
    }

    @Test
    fun `hint do composer - Transcrevendo so ao transcrever, igual para wake word e microfone`() {
        for (state in allStates) {
            val expected = if (state == AssistantState.Transcribing) R.string.assistant_input_transcribing else R.string.assistant_input_hint
            assertEquals(state.toString(), expected, AssistantPresentation.composerHint(state))
        }
    }

    @Test
    fun `campo do composer mostra a fala transcrita e, sem ela, o texto digitado`() {
        assertEquals("acende a luz", AssistantPresentation.composerText("", "acende a luz"))
        assertEquals("acende a luz", AssistantPresentation.composerText("digitando", "acende a luz"))
        assertEquals("digitando", AssistantPresentation.composerText("digitando", null))
        assertEquals("", AssistantPresentation.composerText("", null))
    }
}
