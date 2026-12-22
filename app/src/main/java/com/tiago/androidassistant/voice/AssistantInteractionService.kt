package com.tiago.androidassistant.voice

import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.service.voice.VoiceInteractionService
import android.service.voice.VoiceInteractionSession
import android.service.voice.VoiceInteractionSessionService
import android.speech.RecognitionService
import android.speech.SpeechRecognizer
import android.util.Log
import android.view.View

private const val TAG = "AssistantVoice"

/**
 * Serviço de interação por voz: o que torna o app elegível para "Assistente digital"
 * (`RoleManager.ROLE_ASSISTANT`). Fica vinculado pelo sistema enquanto o app é o
 * assistente padrão; não escuta nada sozinho (hotword do sistema é API privilegiada).
 * Cada invocação (botão/gesto de assistente) cria uma [AssistantSession].
 */
class AssistantInteractionService : VoiceInteractionService() {

    override fun onReady() {
        super.onReady()
        // O assistente não lê a tela: nada de AssistStructure nem screenshot do app em uso.
        setDisabledShowContext(VoiceInteractionSession.SHOW_WITH_ASSIST or VoiceInteractionSession.SHOW_WITH_SCREENSHOT)
        active = this
        Log.i(TAG, "VoiceInteractionService pronto")
    }

    override fun onDestroy() {
        if (active === this) active = null
        super.onDestroy()
    }

    /** Atalho de assistente na tela de bloqueio (com `supportsLaunchVoiceAssistFromKeyguard`). */
    override fun onLaunchVoiceAssistFromKeyguard() {
        Log.i(TAG, "Invocado pela tela de bloqueio")
        startActivity(AssistActivity.intent(this, AssistActivity.SOURCE_KEYGUARD).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    }

    override fun onShutdown() {
        Log.i(TAG, "VoiceInteractionService desligado")
        if (active === this) active = null
        super.onShutdown()
    }

    companion object {
        /**
         * Instância vinculada pelo sistema enquanto o app é o assistente digital (mesmo
         * processo). Usada para abrir a sessão quando "Hey Jarvis" dispara em segundo plano.
         */
        @Volatile
        var active: AssistantInteractionService? = null
            private set

        /** Abre a sessão do assistente (caminho documentado; vale sobre a tela bloqueada). */
        fun showSessionForWake(): Boolean {
            val service = active ?: return false
            return runCatching {
                service.showSession(
                    Bundle().apply { putString(AssistActivity.EXTRA_SOURCE, AssistActivity.SOURCE_WAKE) },
                    VoiceInteractionSession.SHOW_SOURCE_APPLICATION,
                )
            }.onFailure { Log.w(TAG, "showSession falhou", it) }.isSuccess
        }
    }
}

/** Fábrica das sessões de invocação. */
class AssistantSessionService : VoiceInteractionSessionService() {
    override fun onNewSession(args: Bundle?): VoiceInteractionSession = AssistantSession(this)
}

/**
 * Uma invocação do sistema. Sem janela própria: abre a [AssistActivity] (que funciona
 * também sobre a tela de bloqueio) e se esconde, para a janela da sessão (acima dos apps)
 * não cobrir a superfície.
 */
class AssistantSession(context: Context) : VoiceInteractionSession(context) {

    override fun onCreateContentView(): View? = null

    override fun onShow(args: Bundle?, showFlags: Int) {
        super.onShow(args, showFlags)
        // Mostrada pelo próprio app (wake word) ou pelo sistema (botão/gesto de assistente).
        val source = args?.getString(AssistActivity.EXTRA_SOURCE) ?: AssistActivity.SOURCE_SYSTEM
        Log.i(TAG, "Sessão mostrada (flags=$showFlags, origem=$source)")
        startAssistantActivity(AssistActivity.intent(context, source))
        hide()
    }
}

/**
 * Exigido pelo schema de `voice-interaction-service` (`recognitionService`). No Android 12+
 * o atributo não faz nada; até o 11 o sistema o usaria como reconhecedor padrão. Não há
 * reconhecimento para outros apps nesta fase: responde erro em vez de travar o cliente.
 */
class AssistantRecognitionService : RecognitionService() {
    override fun onStartListening(recognizerIntent: Intent?, listener: Callback?) {
        runCatching { listener?.error(SpeechRecognizer.ERROR_CLIENT) }
    }

    override fun onCancel(listener: Callback?) = Unit

    override fun onStopListening(listener: Callback?) = Unit
}
