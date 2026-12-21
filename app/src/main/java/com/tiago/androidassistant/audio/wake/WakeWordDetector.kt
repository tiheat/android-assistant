package com.tiago.androidassistant.audio.wake

import com.tiago.androidassistant.audio.stt.STT_SAMPLE_RATE
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.asSharedFlow

/** Uma detecção da wake word. */
data class WakeWordDetection(
    /** Nome do keyword (o `@nome` do keywords.txt, ex.: `HEY_JARVIS`). */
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

/**
 * Motor de KWS de baixo nível: a semântica do `KeywordSpotter` + `OnlineStream` do
 * sherpa-onnx (um stream só). Separado para a lógica do detector ser testável na JVM.
 */
interface KwsEngine : AutoCloseable {
    fun acceptWaveform(samples: FloatArray)

    /** Há frames suficientes para mais um passo de decode. */
    fun isReady(): Boolean

    fun decode()

    /** Keyword detectado no último decode; vazio se nenhum. */
    fun keyword(): String

    /** Reinicia o stream (obrigatório depois de uma detecção, como nos exemplos oficiais). */
    fun reset()

    /**
     * Descarta TODO o contexto acústico (estado do encoder incluído), como um stream novo.
     * O [reset] do spotter só limpa o resultado: sem isto a detecção depende do áudio
     * ouvido antes (visto no device com WAVs perto do limiar).
     */
    fun restart() = reset()
}

/**
 * [WakeWordDetector] sobre um [KwsEngine], com período refratário: depois de uma
 * detecção, novas detecções em menos de [refractorySamples] são ignoradas (o mesmo
 * "hey jarvis" não dispara duas vezes).
 */
class KwsWakeWordDetector(
    private val engine: KwsEngine,
    private val refractorySamples: Long = DEFAULT_REFRACTORY_MS * STT_SAMPLE_RATE / 1000,
) : WakeWordDetector {

    private val _detections = MutableSharedFlow<WakeWordDetection>(
        extraBufferCapacity = 8,
        onBufferOverflow = BufferOverflow.DROP_OLDEST,
    )
    override val detections: SharedFlow<WakeWordDetection> = _detections.asSharedFlow()

    private var processed = 0L
    private var lastDetection = Long.MIN_VALUE
    private var closed = false

    override fun accept(samples: FloatArray): List<WakeWordDetection> {
        check(!closed) { "WakeWordDetector já foi fechado" }
        if (samples.isEmpty()) return emptyList()
        engine.acceptWaveform(samples)
        processed += samples.size
        var found: MutableList<WakeWordDetection>? = null
        while (engine.isReady()) {
            engine.decode()
            val keyword = engine.keyword()
            if (keyword.isEmpty()) continue
            engine.reset()
            if (lastDetection != Long.MIN_VALUE && processed - lastDetection < refractorySamples) continue
            lastDetection = processed
            val detection = WakeWordDetection(keyword, processed)
            (found ?: mutableListOf<WakeWordDetection>().also { found = it }) += detection
            _detections.tryEmit(detection)
        }
        return found ?: emptyList()
    }

    override fun reset() {
        check(!closed) { "WakeWordDetector já foi fechado" }
        engine.restart()
        processed = 0
        lastDetection = Long.MIN_VALUE
    }

    override fun close() {
        if (!closed) {
            closed = true
            engine.close()
        }
    }

    companion object {
        const val DEFAULT_REFRACTORY_MS = 1_500L
    }
}
