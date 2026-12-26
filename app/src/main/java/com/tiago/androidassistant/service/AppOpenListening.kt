package com.tiago.androidassistant.service

import android.content.Context
import android.util.Log
import com.tiago.androidassistant.AppContainer
import com.tiago.androidassistant.audio.AudioCapture
import com.tiago.androidassistant.core.isSessionActive
import com.tiago.androidassistant.core.isTurnActive
import com.tiago.androidassistant.data.ListeningMode
import com.tiago.androidassistant.voice.AppVisibility
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

/** Regras do modo "Com o app aberto" (issue #95), puras para a JVM. */
object AppOpenPolicy {
    /** O Lume abriu: começa a ouvir se o modo pede, há microfone e nada está rodando. */
    fun shouldStart(mode: ListeningMode, hasMicPermission: Boolean, sessionActive: Boolean): Boolean =
        mode == ListeningMode.APP_OPEN && hasMicPermission && !sessionActive

    /**
     * O Lume saiu da tela: só o modo "Com o app aberto" para (o "Sempre" segue; "Desligada" já
     * está parada). Girar a tela recria a Activity e não conta como sair.
     */
    fun shouldStopOnLeave(mode: ListeningMode, changingConfigurations: Boolean): Boolean =
        mode == ListeningMode.APP_OPEN && !changingConfigurations
}

/**
 * Liga a escuta ao abrir o Lume e desliga ao sair, no modo [ListeningMode.APP_OPEN]. Chamado pela
 * [com.tiago.androidassistant.MainActivity] em `onStart`/`onStop`. O turno em curso (resposta
 * falando) termina antes de parar; voltar ao app antes disso cancela a parada.
 */
object AppOpenListening {
    private const val TAG = "AppOpenListening"
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var pendingStop: Job? = null

    fun onAppStart(context: Context) {
        val app = context.applicationContext
        pendingStop?.cancel()
        pendingStop = null
        scope.launch {
            val container = AppContainer.get(app)
            val mode = runCatching { container.settingsRepository.readListeningMode() }.getOrDefault(ListeningMode.OFF)
            val active = container.assistantController.state.value.isSessionActive
            if (AppOpenPolicy.shouldStart(mode, AudioCapture.hasRecordPermission(app), active)) {
                AssistantService.start(app)?.let { Log.w(TAG, "Escuta com o app aberto não iniciou") }
            }
        }
    }

    fun onAppStop(context: Context, changingConfigurations: Boolean) {
        val app = context.applicationContext
        pendingStop?.cancel()
        pendingStop = scope.launch {
            val container = AppContainer.get(app)
            val mode = runCatching { container.settingsRepository.readListeningMode() }.getOrDefault(ListeningMode.OFF)
            if (!AppOpenPolicy.shouldStopOnLeave(mode, changingConfigurations)) return@launch
            val controller = container.assistantController
            controller.state.first { !it.isTurnActive }
            val stillAppOpen = runCatching { container.settingsRepository.readListeningMode() }.getOrNull() == ListeningMode.APP_OPEN
            if (stillAppOpen && !AppVisibility.isVisible && controller.state.value.isSessionActive) {
                Log.i(TAG, "Lume saiu da tela: parando a escuta com o app aberto")
                AssistantService.stop(app)
            }
        }
    }
}
