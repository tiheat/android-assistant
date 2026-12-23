package com.tiago.androidassistant.audio.vad

import com.tiago.androidassistant.audio.stt.STT_SAMPLE_RATE

/** Parâmetros do Silero VAD. Durações em segundos. */
data class VadConfig(
    val threshold: Float = 0.5f,
    val minSilenceDurationSec: Float = 0.5f,
    val minSpeechDurationSec: Float = 0.25f,
    val maxSpeechDurationSec: Float = 20f,
    /** Amostras por janela; o Silero exige 512 @ 16 kHz. */
    val windowSize: Int = 512,
    val sampleRate: Int = STT_SAMPLE_RATE,
    val numThreads: Int = 1,
    /**
     * Áudio anterior ao início que o Silero marca, colado no comando. O segmento do Silero
     * começa 130–260 ms depois da fala real e cortava a 1ª palavra ("Quanto é…" → "é…").
     */
    val prerollSec: Float = 0.3f,
) {
    val prerollSamples: Int get() = (prerollSec * sampleRate).toInt()

    /**
     * Histórico para recuperar o pre-roll do segmento mais longo: o segmento sai depois da
     * fala inteira e do silêncio que a fecha (o Silero o inclui no fim do segmento).
     */
    val historySamples: Int
        get() = ((maxSpeechDurationSec + minSilenceDurationSec + 1f) * sampleRate).toInt() + prerollSamples
}

/** Eventos de fala emitidos pelo [VoiceActivityDetector]. */
sealed interface VadEvent {
    /** Fala detectada (já passou de `minSpeechDuration`). */
    data object SpeechStarted : VadEvent

    /**
     * Fim de fala (silêncio > `minSilenceDuration`, `maxSpeechDuration` atingido ou flush).
     * [utterance] traz o áudio da fala em PCM float; [startSample] é a posição
     * da 1ª amostra desde o último reset.
     */
    class SpeechEnded(val utterance: FloatArray, val startSample: Long) : VadEvent {
        val durationSec: Float get() = utterance.size.toFloat() / STT_SAMPLE_RATE
    }
}

/**
 * Motor de VAD de baixo nível (o Silero do sherpa-onnx em produção, fake nos testes).
 * Mesma semântica do `com.k2fsa.sherpa.onnx.Vad`: acumula amostras, enfileira
 * segmentos de fala completos e informa se há fala em curso.
 */
interface VadEngine : AutoCloseable {
    fun acceptWaveform(samples: FloatArray)

    /** Há fala em andamento (segmento aberto). */
    fun isSpeechDetected(): Boolean

    /** Remove e devolve o próximo segmento completo, ou `null` se a fila está vazia. */
    fun pollSegment(): VadSegment?

    /** Fecha o segmento em aberto (fim do stream), enfileirando-o. */
    fun flush()

    fun reset()
}

class VadSegment(val startSample: Long, val samples: FloatArray)

/**
 * Segmentador de fala: recebe chunks PCM de qualquer tamanho, entrega ao [engine]
 * em janelas exatas de `windowSize` e converte o estado do engine em [VadEvent]s.
 *
 * Não é thread-safe: chame de uma única coroutine/thread (a de captura de áudio).
 */
class VoiceActivityDetector(
    private val engine: VadEngine,
    private val windowSize: Int = VadConfig().windowSize,
    /** Amostras antes do início do segmento coladas no [VadEvent.SpeechEnded] (0 = nenhuma). */
    private val prerollSamples: Int = 0,
    /** Tamanho do histórico circular de onde sai o pre-roll (> [prerollSamples]). */
    historySamples: Int = 0,
) : AutoCloseable {

    init {
        require(windowSize > 0) { "windowSize deve ser > 0" }
        require(prerollSamples >= 0) { "pre-roll negativo" }
        require(prerollSamples == 0 || historySamples > prerollSamples) { "historySamples precisa caber o pre-roll" }
    }

    private val window = FloatArray(windowSize)
    private var filled = 0

    // Tudo o que foi entregue ao engine desde o reset (posições absolutas, as do VadSegment).
    private val history = FloatArray(if (prerollSamples == 0) 0 else historySamples)
    private var fed = 0L

    /** `true` entre [VadEvent.SpeechStarted] e [VadEvent.SpeechEnded]. */
    var inSpeech: Boolean = false
        private set

    /** Processa [chunk] e devolve os eventos gerados, em ordem. */
    fun accept(chunk: FloatArray): List<VadEvent> {
        val events = ArrayList<VadEvent>(0)
        var offset = 0
        while (offset < chunk.size) {
            val n = minOf(windowSize - filled, chunk.size - offset)
            System.arraycopy(chunk, offset, window, filled, n)
            filled += n
            offset += n
            if (filled == windowSize) {
                feed(window.copyOf())
                filled = 0
                collect(events)
            }
        }
        return events
    }

    /** Fim do stream: entrega o resto da janela, fecha a fala em aberto e devolve os eventos. */
    fun flush(): List<VadEvent> {
        val events = ArrayList<VadEvent>(0)
        if (filled > 0) {
            feed(window.copyOf(filled))
            filled = 0
            collect(events)
        }
        engine.flush()
        collect(events)
        if (inSpeech) {
            // O engine não devolveu segmento (fala curta demais): encerra o estado sem áudio.
            inSpeech = false
        }
        return events
    }

    /** Descarta o áudio pendente e volta ao estado inicial (ex.: ao pausar a escuta). */
    fun reset() {
        filled = 0
        fed = 0
        inSpeech = false
        engine.reset()
    }

    override fun close() = engine.close()

    private fun feed(samples: FloatArray) {
        if (history.isNotEmpty()) {
            for (i in samples.indices) history[((fed + i) % history.size).toInt()] = samples[i]
        }
        fed += samples.size
        engine.acceptWaveform(samples)
    }

    /**
     * O segmento com até [prerollSamples] de áudio anterior, do que ainda está no histórico.
     * [VadEvent.SpeechEnded.startSample] passa a apontar para o início do pre-roll.
     */
    private fun padded(segment: VadSegment): VadEvent.SpeechEnded {
        val start = segment.startSample
        val oldest = maxOf(0L, fed - history.size)
        if (history.isEmpty() || start <= oldest) return VadEvent.SpeechEnded(segment.samples, start)
        val pre = minOf(prerollSamples.toLong(), start - oldest).toInt()
        val out = FloatArray(pre + segment.samples.size)
        val from = start - pre
        for (i in 0 until pre) out[i] = history[((from + i) % history.size).toInt()]
        System.arraycopy(segment.samples, 0, out, pre, segment.samples.size)
        return VadEvent.SpeechEnded(out, from)
    }

    private fun collect(events: MutableList<VadEvent>) {
        while (true) {
            val segment = engine.pollSegment() ?: break
            if (!inSpeech) events += VadEvent.SpeechStarted
            events += padded(segment)
            inSpeech = false
        }
        // Depois de um corte por maxSpeechDuration a fala continua: novo início.
        if (engine.isSpeechDetected() && !inSpeech) {
            inSpeech = true
            events += VadEvent.SpeechStarted
        }
    }
}
