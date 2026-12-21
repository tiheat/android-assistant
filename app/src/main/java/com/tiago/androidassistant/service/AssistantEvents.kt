package com.tiago.androidassistant.service

import com.tiago.androidassistant.audio.wake.WakeWordDetection
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow

/** Estado do [AssistantService], observável pela UI e pela integração do pipeline. */
sealed interface AssistantServiceStatus {
    data object Stopped : AssistantServiceStatus

    /** Baixando/carregando o modelo de wake word. [progress] em 0..1, `null` = carregando. */
    data class Preparing(val progress: Float?) : AssistantServiceStatus

    /** Microfone aberto, KWS escutando "hey jarvis". */
    data object Listening : AssistantServiceStatus

    /** Wake word ouvida; o KWS fica parado até [AssistantService.listen]. */
    data class WakeDetected(val detection: WakeWordDetection) : AssistantServiceStatus

    data class Error(val message: String) : AssistantServiceStatus
}

/**
 * Ponte em processo entre o [AssistantService] e quem consome os eventos (UI,
 * pipeline STT/LLM/TTS da integração). Um por processo, como o `AppContainer`.
 */
object AssistantEvents {
    private val _status = MutableStateFlow<AssistantServiceStatus>(AssistantServiceStatus.Stopped)
    val status: StateFlow<AssistantServiceStatus> = _status.asStateFlow()

    private val _wakeWords = MutableSharedFlow<WakeWordDetection>(
        extraBufferCapacity = 4,
        onBufferOverflow = BufferOverflow.DROP_OLDEST,
    )

    /** Cada wake word detectada (sem replay). */
    val wakeWords: SharedFlow<WakeWordDetection> = _wakeWords.asSharedFlow()

    internal fun publish(status: AssistantServiceStatus) {
        _status.value = status
    }

    internal fun publishWake(detection: WakeWordDetection) {
        _status.value = AssistantServiceStatus.WakeDetected(detection)
        _wakeWords.tryEmit(detection)
    }
}
