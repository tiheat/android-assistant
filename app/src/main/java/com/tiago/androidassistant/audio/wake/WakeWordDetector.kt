package com.tiago.androidassistant.audio.wake

import com.tiago.androidassistant.audio.stt.STT_SAMPLE_RATE
import kotlinx.coroutines.flow.SharedFlow

/** Uma detecção da wake word. */
data class WakeWordDetection(
    /** Nome da wake word (ex.: [MicroWakeWordModel.KEYWORD], `OI_LUME`). */
    val keyword: String,
    /** Amostras processadas até a detecção, desde o último [WakeWordDetector.reset]. */
    val sampleOffset: Long,
) {
    val offsetMillis: Long get() = sampleOffset * 1000 / STT_SAMPLE_RATE
}

/**
 * Detector de wake word em streaming. Recebe PCM float mono 16 kHz em chunks de
 * qualquer tamanho; cada detecção sai no retorno de [accept] e em [detections].
 *
 * Não é thread-safe: alimente de uma única thread (a de captura de áudio).
 */
interface WakeWordDetector : AutoCloseable {
    /** Detecções, na ordem; sem replay (quem coleta depois não recebe as antigas). */
    val detections: SharedFlow<WakeWordDetection>

    /** Processa [samples] (PCM float em [-1, 1], 16 kHz) e devolve as detecções geradas. */
    fun accept(samples: FloatArray): List<WakeWordDetection>

    /** Descarta o contexto acústico (ex.: ao voltar a escutar depois de uma conversa). */
    fun reset()

    /** Libera os recursos nativos; o detector não pode mais ser usado. */
    override fun close()
}
