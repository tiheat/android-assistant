package com.tiago.androidassistant.audio.vad

import com.k2fsa.sherpa.onnx.SileroVadModelConfig
import com.k2fsa.sherpa.onnx.Vad
import com.k2fsa.sherpa.onnx.VadModelConfig
import java.io.File

/**
 * [VadEngine] com Silero VAD via sherpa-onnx 2.0.4.
 *
 * API real do AAR (javap): `Vad(assetManager: AssetManager? = null, config: VadModelConfig)`,
 * `acceptWaveform(FloatArray)`, `isSpeechDetected()`, `empty()`, `front(): SpeechSegment`
 * (`start: Long` em amostras, `samples: FloatArray`), `pop()`, `flush()`, `reset()`, `release()`.
 * Com `assetManager = null` o modelo é lido do sistema de arquivos.
 *
 * Carrega a lib nativa: só funciona em device/emulador, não em teste JVM.
 */
class SherpaSileroVadEngine(
    modelFile: File,
    config: VadConfig = VadConfig(),
) : VadEngine {

    private val vad = Vad(assetManager = null, config = buildSileroVadConfig(modelFile, config))
    private var released = false

    override fun acceptWaveform(samples: FloatArray) = vad.acceptWaveform(samples)

    override fun isSpeechDetected(): Boolean = vad.isSpeechDetected()

    override fun pollSegment(): VadSegment? {
        if (vad.empty()) return null
        val segment = vad.front()
        vad.pop()
        return VadSegment(segment.start, segment.samples)
    }

    override fun flush() = vad.flush()

    override fun reset() = vad.reset()

    override fun close() {
        if (!released) {
            released = true
            vad.release()
        }
    }
}

/** Testável na JVM: as classes de config do AAR não tocam JNI. */
internal fun buildSileroVadConfig(modelFile: File, config: VadConfig): VadModelConfig = VadModelConfig(
    sileroVadModelConfig = SileroVadModelConfig(
        model = modelFile.absolutePath,
        threshold = config.threshold,
        minSilenceDuration = config.minSilenceDurationSec,
        minSpeechDuration = config.minSpeechDurationSec,
        windowSize = config.windowSize,
        maxSpeechDuration = config.maxSpeechDurationSec,
    ),
    sampleRate = config.sampleRate,
    numThreads = config.numThreads,
    provider = "cpu",
    debug = false,
)
