/*
 * Wake word "oi, lume" com microWakeWord (https://github.com/kahrendt/microWakeWord, Apache-2.0):
 * mesmo caminho de inferência streaming de microwakeword/inference.py (commit 4665173) e do
 * ESPHome — features do micro_frontend ([MicroFrontend]), 3 fatias por inferência, saída uint8 e
 * média das últimas 5 inferências. O modelo `oi_lume_v3.tflite` é próprio do Lume (ADR 0027).
 */
package com.tiago.androidassistant.audio.wake

import android.content.Context
import com.tiago.androidassistant.audio.stt.STT_SAMPLE_RATE
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.asSharedFlow
import org.tensorflow.lite.Interpreter
import java.io.IOException
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.security.MessageDigest

/** Parâmetros do detector "oi, lume" (calibráveis no aparelho pelo `files/diag/wake.conf`). */
data class MwwConfig(
    /**
     * Score mínimo (média das últimas [slidingWindow] probabilidades) para disparar. 0,5 foi o
     * limiar avaliado no A32 (ADR 0027: ~45% de recall na voz real; falsos aceites em frases
     * parecidas com "lume"). Experimental até o v5 (#91).
     */
    val threshold: Float = 0.5f,
    /** Depois de uma detecção, ignora novas por este tempo (a mesma fala não dispara duas vezes). */
    val refractoryMs: Long = 1_500,
    /** Inferências na média móvel (5 = ESPHome e `evaluate.py`). */
    val slidingWindow: Int = 5,
    /** Threads do LiteRT. */
    val numThreads: Int = 1,
)

/** Modelo empacotado no APK (61 KB, Apache-2.0; ver ADR 0012/0015/0027). */
object MicroWakeWordModel {
    const val ASSET_PATH = "wake/oi_lume_v3.tflite"

    /** SHA-256 do `stream_state_internal_quant.tflite` do run v3 (ADR 0027). */
    const val SHA256 = "d54134d4b0667eb02ce2842b981059c737439cde251ae07d56b6a9bc71336706"
    const val BYTES = 60_808

    /** Nome devolvido nas detecções. */
    const val KEYWORD = "OI_LUME"

    /** Lê o asset, confere o SHA-256 e devolve um buffer direto (o LiteRT exige direto/mapeado). */
    @Throws(IOException::class)
    fun load(context: Context): ByteBuffer = fromBytes(context.assets.open(ASSET_PATH).use { it.readBytes() })

    @Throws(IOException::class)
    fun fromBytes(bytes: ByteArray): ByteBuffer {
        val sha = MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }
        if (sha != SHA256) throw IOException("Modelo da wake word corrompido (SHA-256 $sha)")
        return ByteBuffer.allocateDirect(bytes.size).order(ByteOrder.nativeOrder()).put(bytes).also { it.rewind() }
    }
}

/**
 * Modelos da wake word antiga (openWakeWord "Hey Jarvis" e KWS sherpa, removidos na issue #90) que
 * versões anteriores baixaram em `filesDir`: ~10 MB sem uso. Apagados uma vez, sem rede.
 */
object LegacyWakeModels {
    private val PATHS = listOf("models/oww-0.5.1", "models/kws-gigaspeech-3.3M", "wake/keywords.txt")

    /** Apaga o que existir; devolve os caminhos removidos (relativos a [filesDir]). */
    fun purge(filesDir: java.io.File): List<String> = PATHS.filter { rel ->
        val f = java.io.File(filesDir, rel)
        f.exists() && f.deleteRecursively()
    }
}

/**
 * Uma inferência do modelo streaming com estado interno: entrada `[1, 3, 40]` int8 (3 fatias de
 * 10 ms), saída `[1, 1]` uint8. LiteRT em produção; fake nos testes JVM.
 */
interface MwwInference : AutoCloseable {
    /** [input] tem 3 × 40 valores int8; devolve a saída crua uint8 (0..255). */
    fun invoke(input: ByteArray): Int

    /** Zera o estado interno do streaming (como um interpretador novo). */
    fun reset()
}

/**
 * Wake word "oi, lume" (microWakeWord v3, **experimental**). Recebe PCM float 16 kHz em blocos
 * de qualquer tamanho; a cada 10 ms gera um vetor de features e, a cada 3, roda o modelo (30 ms).
 * O score é a média das últimas [MwwConfig.slidingWindow] probabilidades (com zeros no começo,
 * como o `np.convolve(..., 'full')` do `evaluate.py`), conferido contra a referência Python
 * (MicroWakeWordTest e MicroWakeWordDeviceTest).
 *
 * Diferenças deliberadas da referência: a entrada int8 satura em vez de dar a volta (o `astype`
 * do numpy faz *wrap* acima de 127; só com features > ~26) e o refratário conta amostras
 * (1,5 s = 50 inferências; o `evaluate.py` pula 50 scores depois do disparo, uma a mais).
 *
 * Não é thread-safe: alimente de uma única thread.
 */
class MicroWakeWordDetector(
    private val inference: MwwInference,
    private val config: MwwConfig = MwwConfig(),
    /** Cada score calculado (um a cada 30 ms), para diagnóstico/calibração. */
    private val onScore: ((Float) -> Unit)? = null,
    private val keyword: String = MicroWakeWordModel.KEYWORD,
) : WakeWordDetector {

    private val _detections = MutableSharedFlow<WakeWordDetection>(
        extraBufferCapacity = 8,
        onBufferOverflow = BufferOverflow.DROP_OLDEST,
    )
    override val detections: SharedFlow<WakeWordDetection> = _detections.asSharedFlow()

    private val frontend = MicroFrontend()
    private val pending = ShortArray(MicroFrontend.STEP)
    private var pendingCount = 0
    private val features = IntArray(MicroFrontend.CHANNELS)
    private val slices = ByteArray(SLICES * MicroFrontend.CHANNELS)
    private var sliceCount = 0
    private val recent = FloatArray(config.slidingWindow)
    private var recentPos = 0
    private var processed = 0L
    private var lastDetection = Long.MIN_VALUE
    private var closed = false
    private val refractorySamples = config.refractoryMs * STT_SAMPLE_RATE / 1000

    init {
        require(config.slidingWindow >= 1) { "slidingWindow >= 1" }
    }

    override fun accept(samples: FloatArray): List<WakeWordDetection> {
        check(!closed) { "WakeWordDetector já foi fechado" }
        var found: MutableList<WakeWordDetection>? = null
        for (s in samples) {
            pending[pendingCount++] = toPcm16(s)
            processed++
            if (pendingCount == MicroFrontend.STEP) {
                pendingCount = 0
                step()?.let { (found ?: mutableListOf<WakeWordDetection>().also { found = it }) += it }
            }
        }
        return found ?: emptyList()
    }

    private fun step(): WakeWordDetection? {
        if (!frontend.processStep(pending, 0, features)) return null
        val base = sliceCount * MicroFrontend.CHANNELS
        for (c in 0 until MicroFrontend.CHANNELS) slices[base + c] = quantize(features[c])
        if (++sliceCount < SLICES) return null
        sliceCount = 0

        val probability = inference.invoke(slices) / 255f
        recent[recentPos] = probability
        recentPos = (recentPos + 1) % recent.size
        var sum = 0f
        for (p in recent) sum += p
        val score = sum / recent.size
        onScore?.invoke(score)
        if (score < config.threshold) return null
        if (lastDetection != Long.MIN_VALUE && processed - lastDetection < refractorySamples) return null
        lastDetection = processed
        return WakeWordDetection(keyword, processed).also { _detections.tryEmit(it) }
    }

    override fun reset() {
        check(!closed) { "WakeWordDetector já foi fechado" }
        frontend.reset()
        inference.reset()
        pendingCount = 0
        sliceCount = 0
        recent.fill(0f)
        recentPos = 0
        processed = 0
        lastDetection = Long.MIN_VALUE
    }

    override fun close() {
        if (!closed) {
            closed = true
            inference.close()
        }
    }

    companion object {
        /** Fatias de features por inferência (passo de 30 ms do modelo). */
        const val SLICES = 3

        /** Quantização da entrada do modelo v3 (`serving_default_inputs`: escala e ponto zero). */
        private const val INPUT_SCALE = 0.10196078568696976f
        private const val INPUT_ZERO_POINT = -128

        /**
         * Feature uint16 do frontend → int8 do modelo, como `Model.quantize_input_data` do
         * microWakeWord: `float32(f × 0,0390625) / escala` (float32), + ponto zero, truncado para zero;
         * satura em [-128, 127].
         */
        fun quantize(feature: Int): Byte {
            val f = feature.toFloat() * MicroFrontend.FLOAT32_SCALE
            val q = (f / INPUT_SCALE).toDouble() + INPUT_ZERO_POINT
            return q.toInt().coerceIn(-128, 127).toByte()
        }

        /** Float [-1, 1] → int16 como `np.clip(x * 32768, ...).astype(int16)` (truncado). */
        private fun toPcm16(s: Float): Short = (s * 32768f).toInt().coerceIn(-32768, 32767).toShort()
    }
}

/**
 * Fábrica do detector "oi, lume" para o [com.tiago.androidassistant.core.SherpaVoiceEngineLoader]:
 * um interpretador LiteRT novo por carga sobre o [model] já lido (e conferido) do APK.
 */
fun microWakeWordFactory(model: ByteBuffer, onScore: ((Float) -> Unit)? = null): (MwwConfig) -> WakeWordDetector = { config ->
    MicroWakeWordDetector(LiteRtMwwInference(model, config.numThreads), config, onScore)
}

/**
 * [MwwInference] no LiteRT 1.4.2 (`org.tensorflow.lite.Interpreter`; saídas conferidas contra o
 * `ai-edge-litert` 2.5.0 da avaliação no MicroWakeWordDeviceTest). O modelo usa variáveis de recurso (`VAR_HANDLE`/
 * `READ_VARIABLE`/`ASSIGN_VARIABLE`) para o estado do streaming; [reset] recria o interpretador,
 * como o `evaluate.py` faz entre arquivos.
 */
class LiteRtMwwInference(private val model: ByteBuffer, private val numThreads: Int = 1) : MwwInference {
    private val input = ByteBuffer.allocateDirect(MicroWakeWordDetector.SLICES * MicroFrontend.CHANNELS).order(ByteOrder.nativeOrder())
    private val output = ByteBuffer.allocateDirect(1).order(ByteOrder.nativeOrder())
    private var interpreter: Interpreter? = create()

    private fun create(): Interpreter {
        model.rewind()
        return Interpreter(model, Interpreter.Options().setNumThreads(numThreads)).also { it.allocateTensors() }
    }

    override fun invoke(input: ByteArray): Int {
        val interp = checkNotNull(interpreter) { "LiteRtMwwInference fechado" }
        this.input.clear()
        this.input.put(input)
        this.input.rewind()
        output.clear()
        interp.run(this.input, output)
        return output.get(0).toInt() and 0xFF
    }

    override fun reset() {
        interpreter?.close()
        interpreter = create()
    }

    override fun close() {
        interpreter?.close()
        interpreter = null
    }
}
