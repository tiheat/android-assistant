package com.tiago.androidassistant.ui.assistant

import androidx.annotation.StringRes
import com.tiago.androidassistant.R
import com.tiago.androidassistant.core.AssistantController
import com.tiago.androidassistant.core.AssistantState
import com.tiago.androidassistant.core.ConversationMessage
import com.tiago.androidassistant.core.ToolActivityState
import com.tiago.androidassistant.ui.designsystem.LumeActionState
import com.tiago.androidassistant.core.acceptsText
import com.tiago.androidassistant.core.canStopReply
import com.tiago.androidassistant.core.isAvailable
import com.tiago.androidassistant.core.isSessionActive
import com.tiago.androidassistant.core.isTurnActive
import com.tiago.androidassistant.ui.designsystem.LumeComposerButton
import com.tiago.androidassistant.ui.designsystem.LumeOrbPhase

/** Texto do estado na tela principal: selo, título e subtítulo (Variante A nos erros). */
data class HeroCopy(
    @StringRes val chip: Int,
    @StringRes val title: Int,
    @StringRes val body: Int?,
    /** Selo com mini ondas (fases ativas) em vez de ponto. */
    val waves: Boolean = false,
    /** Mini ondas se mexem (só enquanto ouve: aguardando a wake word ou capturando o comando). */
    val wavesMoving: Boolean = false,
    /** Selo "Experimental" ao lado do estado: esperando a wake word "oi, Lume" v3 (ADR 0027). */
    val experimentalWake: Boolean = false,
)

/** Cartão de erro da sessão: título do que houve + instrução útil. */
data class ErrorCopy(@StringRes val title: Int, @StringRes val body: Int)

/**
 * Botões da base da tela principal ([START], [RETRY], [STOP] = parar a escuta) e ação do turno na
 * notificação ([CANCEL] ouvindo/transcrevendo/confirmando, [STOP_REPLY] = **Parar** pensando/falando).
 * Na tela, a ação do turno fica só no botão do composer (issue #94), nunca duplicada na base.
 */
enum class MainAction { START, RETRY, STOP, CANCEL, STOP_REPLY }

/** Mapeamento puro estado → apresentação (testável na JVM). */
object AssistantPresentation {

    fun phase(status: AssistantState, micDenied: Boolean = false): LumeOrbPhase = when {
        micDenied && !status.isSessionActive -> LumeOrbPhase.DENIED
        status == AssistantState.Stopped -> LumeOrbPhase.IDLE
        status is AssistantState.Preparing -> LumeOrbPhase.DOWNLOAD
        status == AssistantState.Listening -> LumeOrbPhase.LISTEN
        status is AssistantState.Capturing || status is AssistantState.Confirming -> LumeOrbPhase.CAPTURE
        status == AssistantState.Transcribing -> LumeOrbPhase.TRANSCRIBE
        status == AssistantState.Thinking -> LumeOrbPhase.THINK
        status == AssistantState.Speaking || status == AssistantState.SpeakingListening -> LumeOrbPhase.SPEAK
        else -> LumeOrbPhase.ERROR
    }

    /**
     * Orelhas do orbe (ADR 0031): o Lume ativo e disponível para ouvir ou receber mensagem
     * ([isAvailable], a mesma regra que o controlador usa). Também na fala de uma resposta já
     * completa, quando a wake word e o texto já valem; ocultas pensando, transcrevendo, falando com
     * o texto ainda chegando, desligado, baixando e em erro.
     */
    fun ears(status: AssistantState, micDenied: Boolean = false): Boolean = !micDenied && status.isAvailable

    fun hero(status: AssistantState, micDenied: Boolean = false): HeroCopy = when (phase(status, micDenied)) {
        LumeOrbPhase.IDLE -> HeroCopy(R.string.assistant_status_stopped, R.string.assistant_title_stopped, R.string.assistant_hint_stopped)
        LumeOrbPhase.DOWNLOAD -> {
            val downloading = (status as? AssistantState.Preparing)?.progress != null
            HeroCopy(
                if (downloading) R.string.assistant_status_downloading else R.string.assistant_status_loading,
                R.string.assistant_title_preparing,
                if (downloading) R.string.assistant_hint_downloading else R.string.assistant_hint_loading,
            )
        }
        LumeOrbPhase.LISTEN -> HeroCopy(R.string.assistant_status_listening, R.string.assistant_title_listening, R.string.assistant_hint_listening, waves = true, wavesMoving = true, experimentalWake = true)
        LumeOrbPhase.CAPTURE -> if (status is AssistantState.Confirming) {
            HeroCopy(R.string.assistant_status_confirming, R.string.assistant_title_confirming, R.string.assistant_hint_confirming, waves = true, wavesMoving = true)
        } else {
            HeroCopy(
                R.string.assistant_status_capturing,
                R.string.assistant_title_capturing,
                if ((status as? AssistantState.Capturing)?.speechDetected == true) R.string.assistant_hint_capturing_speech else R.string.assistant_hint_capturing,
                waves = true,
                wavesMoving = true,
            )
        }
        LumeOrbPhase.TRANSCRIBE -> HeroCopy(R.string.assistant_status_transcribing, R.string.assistant_title_transcribing, R.string.assistant_hint_transcribing, waves = true)
        LumeOrbPhase.THINK -> HeroCopy(R.string.assistant_status_thinking, R.string.assistant_title_thinking, R.string.assistant_hint_thinking, waves = true)
        LumeOrbPhase.SPEAK -> HeroCopy(
            R.string.assistant_status_speaking,
            R.string.assistant_title_speaking,
            if (status == AssistantState.SpeakingListening) R.string.assistant_hint_speaking_listening else R.string.assistant_hint_speaking,
            waves = true,
            // Já ouvindo a wake word enquanto termina de falar: as ondas se mexem como em Listening.
            wavesMoving = status == AssistantState.SpeakingListening,
        )
        LumeOrbPhase.ERROR -> HeroCopy(R.string.assistant_status_error, R.string.assistant_title_error, null)
        LumeOrbPhase.DENIED -> HeroCopy(R.string.assistant_status_denied, R.string.assistant_title_denied, R.string.assistant_hint_denied)
    }

    /**
     * Erro da sessão: falha do microfone tem instrução própria; o resto (o caso comum) é a
     * falha ao baixar/carregar os modelos de voz.
     */
    fun sessionError(message: String): ErrorCopy {
        val mic = MIC_HINTS.any { message.contains(it, ignoreCase = true) }
        return if (mic) {
            ErrorCopy(R.string.assistant_error_mic_title, R.string.assistant_error_mic_body)
        } else {
            ErrorCopy(R.string.assistant_error_models_title, R.string.assistant_error_models_body)
        }
    }

    /**
     * Ações da base: só uma fora de sessão (iniciar/tentar de novo) e parar a escuta com sessão. Parar e
     * cancelar o turno ficam no botão do composer ([composerButton]), sem botão extra abaixo do input.
     */
    fun actions(status: AssistantState): List<MainAction> = when {
        status is AssistantState.Error -> listOf(MainAction.RETRY)
        !status.isSessionActive -> listOf(MainAction.START)
        else -> listOf(MainAction.STOP)
    }

    /**
     * Ação do turno na notificação: **Parar** pensando/falando ([canStopReply]), Cancelar ouvindo o
     * comando, transcrevendo ou confirmando; `null` fora de turno.
     */
    fun turnAction(status: AssistantState): MainAction? = when {
        status.canStopReply -> MainAction.STOP_REPLY
        status.isTurnActive -> MainAction.CANCEL
        else -> null
    }

    /**
     * Botão do composer (um só slot, issue #94): com texto, Enviar (vale em qualquer estado; durante um
     * turno, interrompe e substitui). Sem texto: Parar pensando/falando; ouvindo (mini ondas) enquanto
     * captura o comando, transcreve ou confirma (wake word ou microfone; tocar cancela); senão, o
     * microfone, que começa a captura de um comando falado.
     */
    fun composerButton(status: AssistantState, hasText: Boolean): LumeComposerButton = when {
        hasText -> LumeComposerButton.SEND
        status.canStopReply -> LumeComposerButton.STOP
        status is AssistantState.Capturing || status == AssistantState.Transcribing || status is AssistantState.Confirming -> LumeComposerButton.LISTENING
        else -> LumeComposerButton.VOICE
    }

    /**
     * Hint do campo do composer (issue #98): "Transcrevendo…" enquanto a fala é transcrita e ainda
     * não há texto, igual para wake word e microfone (um só jeito de falar no design); senão o convite
     * a digitar. TalkBack lê o mesmo texto.
     */
    @StringRes
    fun composerHint(status: AssistantState): Int =
        if (status == AssistantState.Transcribing) R.string.assistant_input_transcribing else R.string.assistant_input_hint

    /**
     * Texto que o campo do composer mostra: a fala transcrita ([voiceDraft]) tem precedência sobre o
     * que foi digitado enquanto espera o envio automático; sem rascunho, o texto digitado.
     */
    fun composerText(typed: String, voiceDraft: String?): String = voiceDraft ?: typed

    /** Descrição (TalkBack) do botão do composer. */
    @StringRes
    fun composerButtonDescription(button: LumeComposerButton): Int = when (button) {
        LumeComposerButton.SEND -> R.string.assistant_send
        LumeComposerButton.VOICE -> R.string.assistant_voice_command
        LumeComposerButton.LISTENING -> R.string.assistant_listening_cancel
        LumeComposerButton.STOP -> R.string.assistant_stop_reply_description
    }

    /** Cartão "Sempre ouvindo" fica nos estados calmos (sem turno, sem erro/permissão). */
    fun showAlwaysListening(status: AssistantState, micDenied: Boolean): Boolean =
        !micDenied && (status == AssistantState.Stopped || status is AssistantState.Preparing || status == AssistantState.Listening)

    /**
     * Selo de estado no cabeçalho compacto (com conversa, issue #83): o "Ouvindo 'oi, Lume'" de
     * espera sai, porque com o chat iniciado ele só repete o orbe. Os outros estados (capturando,
     * confirmando, pensando, falando, erro, permissão, preparando) seguem com o selo. Sem selo, o
     * estado continua anunciado pela descrição do orbe na região viva.
     */
    fun showHeaderChip(status: AssistantState, micDenied: Boolean): Boolean =
        phase(status, micDenied) != LumeOrbPhase.LISTEN

    /**
     * Texto aceito em qualquer estado (respondido só na tela, ADR 0031): parado/esperando a wake word
     * vai direto; com um turno em curso ([acceptsText] falso) a mensagem interrompe e substitui o turno.
     */
    fun canSend(status: AssistantState): Boolean = true

    private val MIC_HINTS = listOf("microfone", "RECORD_AUDIO", "AudioRecord", "startRecording", "microphone")
}

/** Fase do painel do assistente (spec do painel: Escutando, Transcrevendo, Pensando, Falando, Erro). */
enum class PanelPhase { LISTENING, TRANSCRIBING, THINKING, SPEAKING, ERROR }

/** Cabeçalho do painel. */
data class PanelHeader(
    val orb: LumeOrbPhase,
    @StringRes val chip: Int,
    @StringRes val hint: Int,
    val waves: Boolean = false,
    val wavesMoving: Boolean = false,
    /** Orelhas do orbe: disponível para ouvir ou receber mensagem (regra única, [AssistantPresentation.ears]). */
    val ears: Boolean = false,
)

object AssistPanelPresentation {
    /**
     * Erro quando a sessão parou ou a interação desta invocação terminou com aviso; senão segue a
     * fase do loop. Fora de turno (preparando, esperando o comando) o painel está escutando.
     */
    fun phase(status: AssistantState, notice: String?, micDenied: Boolean = false): PanelPhase = when {
        status is AssistantState.Error || micDenied -> PanelPhase.ERROR
        status == AssistantState.Transcribing -> PanelPhase.TRANSCRIBING
        status == AssistantState.Thinking -> PanelPhase.THINKING
        status == AssistantState.Speaking || status == AssistantState.SpeakingListening -> PanelPhase.SPEAKING
        status is AssistantState.Capturing || status is AssistantState.Confirming -> PanelPhase.LISTENING
        notice != null && unlockNote(notice) == null -> PanelPhase.ERROR
        else -> PanelPhase.LISTENING
    }

    /** Cabeçalho do painel (orbe 48 dp + selo + subtítulo) para a fase e o estado do loop. */
    fun header(phase: PanelPhase, status: AssistantState, micDenied: Boolean = false, awaitingUnlock: Boolean = false): PanelHeader =
        baseHeader(phase, status, micDenied, awaitingUnlock)
            .copy(ears = phase != PanelPhase.ERROR && AssistantPresentation.ears(status, micDenied))

    private fun baseHeader(phase: PanelPhase, status: AssistantState, micDenied: Boolean, awaitingUnlock: Boolean): PanelHeader = when (phase) {
        PanelPhase.ERROR -> if (micDenied) {
            PanelHeader(LumeOrbPhase.DENIED, R.string.assistant_status_denied, R.string.assistant_title_denied)
        } else {
            PanelHeader(LumeOrbPhase.ERROR, R.string.assist_status_error, R.string.assist_hint_error)
        }
        PanelPhase.TRANSCRIBING -> PanelHeader(LumeOrbPhase.TRANSCRIBE, R.string.assist_status_transcribing, R.string.assist_hint_transcribing, waves = true)
        PanelPhase.THINKING -> PanelHeader(LumeOrbPhase.THINK, R.string.assist_status_thinking, R.string.assist_hint_thinking, waves = true)
        PanelPhase.SPEAKING -> if (status == AssistantState.SpeakingListening) {
            PanelHeader(LumeOrbPhase.SPEAK, R.string.assist_status_speaking, R.string.assist_hint_speaking_listening, waves = true, wavesMoving = true)
        } else {
            PanelHeader(LumeOrbPhase.SPEAK, R.string.assist_status_speaking, R.string.assist_hint_speaking, waves = true)
        }
        PanelPhase.LISTENING -> when (status) {
            is AssistantState.Preparing -> PanelHeader(LumeOrbPhase.DOWNLOAD, R.string.assist_status_preparing, R.string.assistant_hint_loading)
            AssistantState.Listening -> PanelHeader(LumeOrbPhase.LISTEN, R.string.assistant_status_listening, R.string.assist_hint_wake, waves = true, wavesMoving = true)
            AssistantState.Stopped -> if (awaitingUnlock) {
                PanelHeader(LumeOrbPhase.IDLE, R.string.assist_status_awaiting_unlock, R.string.assist_hint_awaiting_unlock)
            } else {
                PanelHeader(LumeOrbPhase.IDLE, R.string.assist_status_done, R.string.assist_hint_done)
            }
            is AssistantState.Confirming -> PanelHeader(LumeOrbPhase.CAPTURE, R.string.assist_status_confirming, R.string.assist_hint_confirming, waves = true, wavesMoving = true)
            else -> PanelHeader(LumeOrbPhase.CAPTURE, R.string.assist_status_listening, R.string.assist_hint_listening, waves = true, wavesMoving = true)
        }
    }

    /**
     * Avisos do fluxo de desbloqueio (pedido expirado/descartado/não confirmado) não são erro de
     * resposta: o painel mostra uma nota informativa em vez do cartão de erro.
     */
    @StringRes
    fun unlockNote(notice: String?): Int? = when (notice) {
        AssistantController.NOTICE_UNLOCK_EXPIRED -> R.string.assist_note_unlock_expired
        AssistantController.NOTICE_UNLOCK_DISCARDED -> R.string.assist_note_unlock_discarded
        AssistantController.NOTICE_UNLOCK_NOT_CONFIRMED -> R.string.assist_note_unlock_not_confirmed
        else -> null
    }

    /** Privacidade sobre a tela de bloqueio: só a troca desta invocação (mensagens depois de [since]). */
    fun exchange(messages: List<ConversationMessage>, since: Long): List<ConversationMessage> = messages.filter { it.id > since }
}

/** Itens do modo agêntico na conversa (issue #80): textos e aparência das ações, testáveis na JVM. */
object ConversationPresentation {
    @StringRes
    fun actionsTitle(count: Int): Int = if (count == 1) R.string.assistant_actions_title_one else R.string.assistant_actions_title_many

    @StringRes
    fun statusText(state: ToolActivityState): Int = when (state) {
        ToolActivityState.RUNNING -> R.string.assistant_action_running
        ToolActivityState.DONE -> R.string.assistant_action_done
        ToolActivityState.AWAITING_CONFIRMATION -> R.string.assistant_action_awaiting_confirmation
        ToolActivityState.AWAITING_UNLOCK -> R.string.assistant_action_awaiting_unlock
        ToolActivityState.UNLOCKED -> R.string.assistant_action_unlocked
        ToolActivityState.DENIED -> R.string.assistant_action_denied
        ToolActivityState.DECLINED -> R.string.assistant_action_declined
        ToolActivityState.FAILED -> R.string.assistant_action_failed
        ToolActivityState.TIMED_OUT -> R.string.assistant_action_timed_out
        ToolActivityState.INTERRUPTED -> R.string.assistant_action_interrupted
    }

    fun look(state: ToolActivityState): LumeActionState = when (state) {
        ToolActivityState.RUNNING -> LumeActionState.RUNNING
        ToolActivityState.DONE, ToolActivityState.UNLOCKED -> LumeActionState.DONE
        ToolActivityState.AWAITING_CONFIRMATION -> LumeActionState.CONFIRM
        ToolActivityState.AWAITING_UNLOCK -> LumeActionState.UNLOCK
        ToolActivityState.DENIED, ToolActivityState.DECLINED, ToolActivityState.INTERRUPTED -> LumeActionState.STOPPED
        ToolActivityState.FAILED, ToolActivityState.TIMED_OUT -> LumeActionState.ERROR
    }
}
