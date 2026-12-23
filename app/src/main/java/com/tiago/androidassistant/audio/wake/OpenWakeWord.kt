/*
 * Adaptação/reimplementação em Kotlin, para Android, do pipeline de inferência do openWakeWord
 * v0.5.1 (openwakeword/utils.py AudioFeatures e openwakeword/model.py):
 * https://github.com/dscripka/openWakeWord
 *
 * Copyright (c) David Scripka e contribuidores do openWakeWord.
 * Código original licenciado sob Apache License, Version 2.0:
 * https://github.com/dscripka/openWakeWord/blob/v0.5.1/LICENSE
 * Texto completo em app/src/main/assets/licenses/Apache-2.0.txt; créditos e diferenças em
 * app/src/main/assets/licenses/OpenWakeWord-NOTICE.txt e THIRD_PARTY_NOTICES.md.
 *
 * Os modelos pré-treinados (hey_jarvis_v0.1.onnx, melspectrogram.onnx e embedding_model.onnx)
 * NÃO são Apache-2.0: são © David Scripka e licenciados sob CC BY-NC-SA 4.0 (uso não comercial,
 * atribuição e share-alike), baixados em runtime — ver licenses/CC-BY-NC-SA-4.0.txt.
 */
package com.tiago.androidassistant.audio.wake

import ai.onnxruntime.OnnxTensor
import ai.onnxruntime.OrtEnvironment
import ai.onnxruntime.OrtSession
import com.tiago.androidassistant.audio.stt.STT_SAMPLE_RATE
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.asSharedFlow
import java.nio.FloatBuffer

/** Parâmetros do openWakeWord. */
data class OwwConfig(
    /**
     * Score mínimo (0..1) para disparar. 0.5 é o padrão do openWakeWord; no WAV real do usuário
     * as falas deram 0.86–0.98 e os negativos pt no máximo 0.21. Calibrar com a build de diagnóstico.
     */
    val threshold: Float = 0.5f,
    /** Depois de uma detecção, ignora novas por este tempo (a mesma fala não dispara duas vezes). */
    val refractoryMs: Long = 1_500,
    /** Threads do ORT por sessão. */
    val numThreads: Int = 1,
)

/**
 * Inferência dos 3 modelos do openWakeWord (ORT em produção, fake nos testes).
 * Entradas em escala int16 (−32768..32767, sem normalizar), como o modelo foi treinado.
 */
interface OwwInference : AutoCloseable {
    /** Áudio → frames do mel-espectrograma (saída crua do modelo, `n` × 32). */
    fun melspectrogram(samples: FloatArray): Array<FloatArray>

    /** Janela de 76 frames mel (já transformados) → embedding de 96. */
    fun embedding(window: Array<FloatArray>): FloatArray

    /** Últimos 16 embeddings → score da keyword (0..1). */
    fun classify(features: Array<FloatArray>): Float
}

/**
 * Wake word "Hey Jarvis" com openWakeWord: o mesmo streaming da biblioteca Python
 * (`openwakeword.utils.AudioFeatures`), conferido contra ela no WAV real e nos de teste:
 *
 * - a cada bloco de 1280 amostras (80 ms), mel-espectrograma das últimas 1280 + 480;
 * - frames mel transformados (`x / 10 + 2`) num buffer de 76 (inicializado com 1);
 * - um embedding por bloco; o classificador roda sobre os últimos 16 embeddings (~1,3 s).
 *
 * Diferença deliberada: a biblioteca inicializa o buffer de embeddings com ruído aleatório; aqui
 * o score só sai quando há 16 embeddings reais (sem disparo nos primeiros ~1,3 s).
 *
 * Não é thread-safe: alimente de uma única thread.
 */
class OpenWakeWordDetector(
    private val inference: OwwInference,
    private val config: OwwConfig = OwwConfig(),
    /** Cada score calculado (um por bloco de 80 ms), para diagnóstico/calibração. */
    private val onScore: ((Float) -> Unit)? = null,
    private val keyword: String = WakeKeywords.HEY_JARVIS,
) : WakeWordDetector {

    private val _detections = MutableSharedFlow<WakeWordDetection>(
        extraBufferCapacity = 8,
        onBufferOverflow = BufferOverflow.DROP_OLDEST,
    )
    override val detections: SharedFlow<WakeWordDetection> = _detections.asSharedFlow()

    private val pending = FloatArray(BLOCK)
    private var pendingCount = 0
    private val raw = FloatArray(BLOCK + CONTEXT)
    private var rawCount = 0
    private val mels = ArrayDeque<FloatArray>()
    private val features = ArrayDeque<FloatArray>()
    private var processed = 0L
    private var lastDetection = Long.MIN_VALUE
    private var closed = false
    private val refractorySamples = config.refractoryMs * STT_SAMPLE_RATE / 1000

    init {
        resetBuffers()
    }

    override fun accept(samples: FloatArray): List<WakeWordDetection> {
        check(!closed) { "WakeWordDetector já foi fechado" }
        var found: MutableList<WakeWordDetection>? = null
        for (s in samples) {
            pending[pendingCount++] = s * INT16_SCALE
            if (pendingCount == BLOCK) {
                pendingCount = 0
                processed += BLOCK
                processBlock()?.let { (found ?: mutableListOf<WakeWordDetection>().also { found = it }) += it }
            }
        }
        return found ?: emptyList()
    }

    private fun processBlock(): WakeWordDetection? {
        // Janela deslizante de até 1280 + 480 amostras (contexto do mel entre blocos).
        if (rawCount + BLOCK > raw.size) {
            val keep = raw.size - BLOCK
            System.arraycopy(raw, rawCount - keep, raw, 0, keep)
            rawCount = keep
        }
        System.arraycopy(pending, 0, raw, rawCount, BLOCK)
        rawCount += BLOCK

        for (frame in inference.melspectrogram(raw.copyOf(rawCount))) {
            mels.addLast(FloatArray(frame.size) { frame[it] / 10f + 2f })
            if (mels.size > MEL_WINDOW) mels.removeFirst()
        }
        features.addLast(inference.embedding(mels.toTypedArray()))
        if (features.size > FEATURE_WINDOW) features.removeFirst()
        if (features.size < FEATURE_WINDOW) return null

        val score = inference.classify(features.toTypedArray())
        onScore?.invoke(score)
        if (score < config.threshold) return null
        if (lastDetection != Long.MIN_VALUE && processed - lastDetection < refractorySamples) return null
        lastDetection = processed
        return WakeWordDetection(keyword, processed).also { _detections.tryEmit(it) }
    }

    override fun reset() {
        check(!closed) { "WakeWordDetector já foi fechado" }
        resetBuffers()
    }

    private fun resetBuffers() {
        pendingCount = 0
        rawCount = 0
        mels.clear()
        repeat(MEL_WINDOW) { mels.addLast(FloatArray(MEL_BINS) { 1f }) }
        features.clear()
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
        const val BLOCK = 1280
        const val CONTEXT = 480
        const val MEL_WINDOW = 76
        const val MEL_BINS = 32
        const val FEATURE_WINDOW = 16
        const val EMBEDDING_DIM = 96
        private const val INT16_SCALE = 32768f
    }
}

/** [OwwInference] no ONNX Runtime (Android ou desktop: mesma API `ai.onnxruntime`). */
class OnnxOwwInference(files: OwwModelFiles, numThreads: Int = 1) : OwwInference {
    private val env = OrtEnvironment.getEnvironment()
    private val options = OrtSession.SessionOptions().apply {
        setIntraOpNumThreads(numThreads)
        setInterOpNumThreads(1)
        setOptimizationLevel(OrtSession.SessionOptions.OptLevel.ALL_OPT)
    }
    private val sessions = mutableListOf<OrtSession>()
    private val mel = open(files.melspectrogram)
    private val emb = open(files.embedding)
    private val cls = open(files.wakeWord)
    private val melInput = mel.inputNames.first()
    private val embInput = emb.inputNames.first()
    private val clsInput = cls.inputNames.first()

    private fun open(file: java.io.File): OrtSession = try {
        env.createSession(file.absolutePath, options).also { sessions += it }
    } catch (e: Exception) {
        close()
        throw e
    }

    override fun melspectrogram(samples: FloatArray): Array<FloatArray> {
        val out = run(mel, melInput, samples, longArrayOf(1, samples.size.toLong()))
        val frames = out.size / OpenWakeWordDetector.MEL_BINS
        return Array(frames) { f -> out.copyOfRange(f * OpenWakeWordDetector.MEL_BINS, (f + 1) * OpenWakeWordDetector.MEL_BINS) }
    }

    override fun embedding(window: Array<FloatArray>): FloatArray {
        val flat = FloatArray(window.size * OpenWakeWordDetector.MEL_BINS)
        window.forEachIndexed { i, row -> System.arraycopy(row, 0, flat, i * OpenWakeWordDetector.MEL_BINS, row.size) }
        return run(emb, embInput, flat, longArrayOf(1, window.size.toLong(), OpenWakeWordDetector.MEL_BINS.toLong(), 1))
    }

    override fun classify(features: Array<FloatArray>): Float {
        val flat = FloatArray(features.size * OpenWakeWordDetector.EMBEDDING_DIM)
        features.forEachIndexed { i, row -> System.arraycopy(row, 0, flat, i * OpenWakeWordDetector.EMBEDDING_DIM, row.size) }
        return run(cls, clsInput, flat, longArrayOf(1, features.size.toLong(), OpenWakeWordDetector.EMBEDDING_DIM.toLong()))[0]
    }

    private fun run(session: OrtSession, input: String, data: FloatArray, shape: LongArray): FloatArray =
        OnnxTensor.createTensor(env, FloatBuffer.wrap(data), shape).use { tensor ->
            session.run(mapOf(input to tensor)).use { result ->
                val buffer = (result.get(0) as OnnxTensor).floatBuffer
                FloatArray(buffer.remaining()).also { buffer.get(it) }
            }
        }

    override fun close() {
        sessions.forEach { runCatching { it.close() } }
        sessions.clear()
        runCatching { options.close() }
    }
}
