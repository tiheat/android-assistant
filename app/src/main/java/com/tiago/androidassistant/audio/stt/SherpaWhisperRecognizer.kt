package com.tiago.androidassistant.audio.stt

import android.util.Log
import com.k2fsa.sherpa.onnx.FeatureConfig
import com.k2fsa.sherpa.onnx.OfflineModelConfig
import com.k2fsa.sherpa.onnx.OfflineRecognizer
import com.k2fsa.sherpa.onnx.OfflineRecognizerConfig
import com.k2fsa.sherpa.onnx.OfflineWhisperModelConfig
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File
import java.util.concurrent.atomic.AtomicBoolean

/** Threads do ORT para o Whisper: 4 deu RTF 0,33 no Galaxy A32 (2 threads: 0,43). */
const val DEFAULT_WHISPER_THREADS: Int = 4

/**
 * Teto de tokens por segundo de áudio no greedy search. O padrão do sherpa-onnx 2.0.4 (6)
 * corta frases em português rápido no meio ("decode stopped at the token limit"); 15 dá folga
 * sem deixar uma alucinação em loop ir longe (o teto absoluto de 224 tokens continua).
 */
internal const val WHISPER_MAX_TOKENS_PER_SECOND: String = "15"
private const val OPTION_MAX_TOKENS_PER_SECOND = "max_tokens_per_second"
private const val TAG = "Assistant"

/** A falha do setOption é da lib, igual em todo stream: um aviso por processo basta. */
private val setOptionFailureLogged = AtomicBoolean(false)

/** Caminhos dos arquivos do Whisper exportado para sherpa-onnx. */
data class WhisperModelFiles(
    val encoder: File,
    val decoder: File,
    val tokens: File,
)

/**
 * STT com Whisper (tiny multilíngue INT8) via sherpa-onnx 2.0.4.
 *
 * API real do AAR 2.0.4 (conferida com javap no classes.jar): não existe
 * `OfflineRecognizer.fromWhisper`; o reconhecedor é criado com
 * `OfflineRecognizer(assetManager = null, config)` — `assetManager` nulo faz o
 * JNI ler os modelos do sistema de arquivos (`newFromFile`).
 *
 * O construtor carrega a lib nativa e os modelos (~100 MB): crie fora da main thread.
 * Só funciona em device/emulador (arm64-v8a ou x86_64), não em teste JVM.
 */
class SherpaWhisperRecognizer(
    files: WhisperModelFiles,
    language: String = "pt",
    numThreads: Int = DEFAULT_WHISPER_THREADS,
    private val dispatcher: CoroutineDispatcher = Dispatchers.Default,
) : SpeechRecognizer {

    private val recognizer = OfflineRecognizer(
        assetManager = null,
        config = buildWhisperRecognizerConfig(files, language, numThreads),
    )

    // Um decode por vez: o recognizer é compartilhado e liberado em close().
    private val mutex = Mutex()

    @Volatile
    private var closed = false
    private var released = false

    override suspend fun transcribe(samples: FloatArray, sampleRate: Int): String {
        if (samples.isEmpty()) return ""
        return withContext(dispatcher) {
            mutex.withLock {
                check(!closed) { "SherpaWhisperRecognizer já foi fechado" }
                val stream = recognizer.createStream()
                try {
                    // Opção por stream do 2.0.4; se a lib não conhecer, segue com o padrão (loga uma vez).
                    try {
                        stream.setOption(OPTION_MAX_TOKENS_PER_SECOND, WHISPER_MAX_TOKENS_PER_SECOND)
                    } catch (e: Throwable) {
                        if (setOptionFailureLogged.compareAndSet(false, true)) {
                            Log.w(TAG, "Whisper sem $OPTION_MAX_TOKENS_PER_SECOND; usando o teto padrão", e)
                        }
                    }
                    stream.acceptWaveform(samples, sampleRate)
                    recognizer.decode(stream)
                    cleanWhisperText(recognizer.getResult(stream).text)
                } finally {
                    stream.release()
                    // close() chamado durante o decode: libera agora, com o lock.
                    if (closed) releaseNative()
                }
            }
        }
    }

    override fun close() {
        closed = true
        // Se um decode estiver rodando, ele libera ao terminar (ver transcribe).
        if (mutex.tryLock()) {
            try {
                releaseNative()
            } finally {
                mutex.unlock()
            }
        }
    }

    private fun releaseNative() {
        if (!released) {
            released = true
            recognizer.release()
        }
    }
}

/**
 * Monta a configuração do recognizer. Separado para ser testável na JVM
 * (as classes de config do AAR são data classes puras, sem JNI).
 */
internal fun buildWhisperRecognizerConfig(
    files: WhisperModelFiles,
    language: String = "pt",
    numThreads: Int = DEFAULT_WHISPER_THREADS,
): OfflineRecognizerConfig = OfflineRecognizerConfig(
    featConfig = FeatureConfig(sampleRate = STT_SAMPLE_RATE, featureDim = 80),
    modelConfig = OfflineModelConfig(
        whisper = OfflineWhisperModelConfig(
            encoder = files.encoder.absolutePath,
            decoder = files.decoder.absolutePath,
            language = language,
            task = "transcribe",
        ),
        tokens = files.tokens.absolutePath,
        numThreads = numThreads,
        provider = "cpu",
        modelType = "whisper",
        debug = false,
    ),
    decodingMethod = "greedy_search",
)
