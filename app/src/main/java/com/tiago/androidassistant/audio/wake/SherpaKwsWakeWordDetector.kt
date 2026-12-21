package com.tiago.androidassistant.audio.wake

import com.k2fsa.sherpa.onnx.FeatureConfig
import com.k2fsa.sherpa.onnx.KeywordSpotter
import com.k2fsa.sherpa.onnx.KeywordSpotterConfig
import com.k2fsa.sherpa.onnx.OnlineModelConfig
import com.k2fsa.sherpa.onnx.OnlineStream
import com.k2fsa.sherpa.onnx.OnlineTransducerModelConfig
import com.tiago.androidassistant.audio.stt.STT_SAMPLE_RATE
import java.io.File

/** Parâmetros do KWS. Os defaults de score/threshold valem para keywords sem `:x`/`#y`. */
data class KwsConfig(
    val numThreads: Int = 1,
    val maxActivePaths: Int = 4,
    /** Boost padrão do keyword; o `:1.5` do keywords.txt sobrepõe. */
    val keywordsScore: Float = 1.5f,
    /** Limiar padrão (maior = menos falsos positivos); o `#0.25` do keywords.txt sobrepõe. */
    val keywordsThreshold: Float = 0.25f,
    val numTrailingBlanks: Int = 2,
    val refractoryMs: Long = KwsWakeWordDetector.DEFAULT_REFRACTORY_MS,
)

/**
 * Wake word com sherpa-onnx KWS (zipformer2 transducer, open-vocabulary) do AAR 2.0.4.
 *
 * API real do AAR (javap): `KeywordSpotter(assetManager: AssetManager? = null,
 * config: KeywordSpotterConfig)`, `createStream(keywords: String = ""): OnlineStream`,
 * `isReady(stream)`, `decode(stream)`, `getResult(stream): KeywordSpotterResult`
 * (`keyword: String`, vazio se nada), `reset(stream)`, `release()`;
 * `OnlineStream.acceptWaveform(FloatArray, sampleRate)`, `release()`.
 * Com `assetManager = null` tudo (modelo e `keywordsFile`) é lido do sistema de arquivos;
 * por isso o keywords.txt do asset é copiado para disco ([WakeKeywords.materialize]).
 *
 * Carrega a lib nativa e o modelo: crie fora da main thread. Só roda em device/emulador.
 */
class SherpaKwsWakeWordDetector private constructor(
    delegate: KwsWakeWordDetector,
) : WakeWordDetector by delegate {

    constructor(
        files: KwsModelFiles,
        keywordsFile: File,
        config: KwsConfig = KwsConfig(),
    ) : this(
        KwsWakeWordDetector(
            engine = SherpaKwsEngine(buildKwsConfig(files, keywordsFile, config)),
            refractorySamples = config.refractoryMs * STT_SAMPLE_RATE / 1000,
        ),
    )
}

/** [KwsEngine] sobre um `KeywordSpotter` + um `OnlineStream`. */
internal class SherpaKwsEngine(config: KeywordSpotterConfig) : KwsEngine {
    private val spotter = KeywordSpotter(assetManager = null, config = config)
    private var stream: OnlineStream = spotter.createStream()
    private var released = false

    override fun acceptWaveform(samples: FloatArray) = stream.acceptWaveform(samples, STT_SAMPLE_RATE)

    override fun isReady(): Boolean = spotter.isReady(stream)

    override fun decode() = spotter.decode(stream)

    override fun keyword(): String = spotter.getResult(stream).keyword

    override fun reset() = spotter.reset(stream)

    override fun restart() {
        if (released) return
        stream.release()
        stream = spotter.createStream()
    }

    override fun close() {
        if (!released) {
            released = true
            stream.release()
            spotter.release()
        }
    }
}

/** Testável na JVM: as classes de config do AAR não tocam JNI. */
internal fun buildKwsConfig(
    files: KwsModelFiles,
    keywordsFile: File,
    config: KwsConfig = KwsConfig(),
): KeywordSpotterConfig = KeywordSpotterConfig(
    featConfig = FeatureConfig(sampleRate = STT_SAMPLE_RATE, featureDim = 80),
    modelConfig = OnlineModelConfig(
        transducer = OnlineTransducerModelConfig(
            encoder = files.encoder.absolutePath,
            decoder = files.decoder.absolutePath,
            joiner = files.joiner.absolutePath,
        ),
        tokens = files.tokens.absolutePath,
        numThreads = config.numThreads,
        provider = "cpu",
        modelType = "zipformer2",
        debug = false,
    ),
    maxActivePaths = config.maxActivePaths,
    keywordsFile = keywordsFile.absolutePath,
    keywordsScore = config.keywordsScore,
    keywordsThreshold = config.keywordsThreshold,
    numTrailingBlanks = config.numTrailingBlanks,
)
