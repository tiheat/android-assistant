package com.tiago.androidassistant.audio.stt

import android.content.Context
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException
import java.security.MessageDigest

/** Um arquivo de modelo com origem e verificação fixadas. */
data class ModelFile(
    /** Caminho relativo a `filesDir/models`. */
    val relativePath: String,
    val url: String,
    val sizeBytes: Long,
    /** SHA-256 em hex minúsculo. */
    val sha256: String,
)

/** Arquivos necessários para STT (Whisper) + VAD (Silero). */
data class SttModelCatalog(
    val whisperEncoder: ModelFile,
    val whisperDecoder: ModelFile,
    val whisperTokens: ModelFile,
    val sileroVad: ModelFile,
) {
    val all: List<ModelFile> get() = listOf(whisperEncoder, whisperDecoder, whisperTokens, sileroVad)
    val totalBytes: Long get() = all.sumOf { it.sizeBytes }

    companion object {
        // Revisão fixada do repo HF (2024-07-13) para os arquivos não mudarem por baixo.
        private const val WHISPER_BASE =
            "https://huggingface.co/csukuangfj/sherpa-onnx-whisper-tiny/resolve/" +
                "65176e2deb88badc814a94058666cadccc29b61c"

        /** Whisper tiny multilíngue INT8 + Silero VAD (~104 MB no total). */
        val DEFAULT = SttModelCatalog(
            whisperEncoder = ModelFile(
                relativePath = "whisper-tiny/tiny-encoder.int8.onnx",
                url = "$WHISPER_BASE/tiny-encoder.int8.onnx",
                sizeBytes = 12_937_772,
                sha256 = "d24fb083ae3b1041fc24e97971d60e280c9342201fbb67b0ab428a8b4a51a434",
            ),
            whisperDecoder = ModelFile(
                relativePath = "whisper-tiny/tiny-decoder.int8.onnx",
                url = "$WHISPER_BASE/tiny-decoder.int8.onnx",
                sizeBytes = 89_855_401,
                sha256 = "d2fece8dd42771f1df975c6c0445770d0c292bf7547c2cae04a6c0cc57540925",
            ),
            whisperTokens = ModelFile(
                relativePath = "whisper-tiny/tiny-tokens.txt",
                url = "$WHISPER_BASE/tiny-tokens.txt",
                sizeBytes = 816_730,
                sha256 = "b34b360dbb493e781e479794586d661700670d65564001f23024971d1f2fa126",
            ),
            // O repo HF "csukuangfj/sherpa-onnx-vad-silero" não existe; esta é a fonte
            // usada pelos exemplos oficiais do sherpa-onnx (release "asr-models").
            sileroVad = ModelFile(
                relativePath = "silero-vad/silero_vad.onnx",
                url = "https://github.com/k2-fsa/sherpa-onnx/releases/download/asr-models/silero_vad.onnx",
                sizeBytes = 643_854,
                sha256 = "9e2449e1087496d8d4caba907f23e0bd3f78d91fa552479bb9c23ac09cbb1fd6",
            ),
        )
    }
}

/** Caminhos absolutos dos modelos prontos para uso. */
data class SttModelPaths(
    val whisper: WhisperModelFiles,
    val sileroVad: File,
)

sealed interface ModelState {
    data object NotDownloaded : ModelState

    data class Downloading(val downloadedBytes: Long, val totalBytes: Long) : ModelState {
        /** 0.0..1.0 */
        val progress: Float
            get() = if (totalBytes <= 0) 0f else (downloadedBytes.toFloat() / totalBytes).coerceIn(0f, 1f)
    }

    data class Ready(val paths: SttModelPaths) : ModelState

    data class Error(val message: String, val cause: Throwable? = null) : ModelState
}

class ModelVerificationException(message: String) : IOException(message)

/**
 * Baixa sob demanda (1ª execução) os modelos de STT/VAD para `filesDir/models`.
 *
 * - Verificação rápida ([refresh]): arquivo existe e tem o tamanho esperado.
 * - Após o download: tamanho + SHA-256; divergência apaga o arquivo e vira [ModelState.Error].
 * - Download vai para `<arquivo>.part` e só é renomeado depois de verificado.
 * - Cancelar a coroutine de [ensureReady] apaga o `.part` e volta para [ModelState.NotDownloaded].
 */
class ModelStore(
    private val modelsDir: File,
    private val http: ModelHttpClient = OkHttpModelHttpClient(),
    private val catalog: SttModelCatalog = SttModelCatalog.DEFAULT,
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
) {
    private val mutex = Mutex()
    private val _state = MutableStateFlow<ModelState>(ModelState.NotDownloaded)
    val state: StateFlow<ModelState> = _state.asStateFlow()

    init {
        refresh()
    }

    /** Reavalia o disco (barato: só existência e tamanho) e atualiza [state]. */
    fun refresh(): ModelState {
        val current = _state.value
        if (current is ModelState.Downloading) return current
        val next = if (catalog.all.all(::isPresent)) ModelState.Ready(paths()) else ModelState.NotDownloaded
        // Mantém o erro visível até a próxima tentativa, se os arquivos continuam faltando.
        if (!(current is ModelState.Error && next is ModelState.NotDownloaded)) _state.value = next
        return _state.value
    }

    /** Caminhos se os modelos já estão no disco; `null` caso contrário. */
    fun readyPaths(): SttModelPaths? = (refresh() as? ModelState.Ready)?.paths

    /**
     * Garante os modelos no disco, baixando o que faltar. Chamadas concorrentes
     * esperam o mesmo download. Lança a falha depois de publicá-la em [state].
     */
    suspend fun ensureReady(): SttModelPaths = mutex.withLock {
        withContext(ioDispatcher) {
            val missing = catalog.all.filterNot(::isPresent)
            if (missing.isEmpty()) {
                return@withContext paths().also { _state.value = ModelState.Ready(it) }
            }
            val total = catalog.totalBytes
            var done = catalog.all.filter(::isPresent).sumOf { it.sizeBytes }
            _state.value = ModelState.Downloading(done, total)
            try {
                for (file in missing) {
                    val base = done
                    download(file) { written -> _state.value = ModelState.Downloading(base + written, total) }
                    done += file.sizeBytes
                    _state.value = ModelState.Downloading(done, total)
                }
                paths().also { _state.value = ModelState.Ready(it) }
            } catch (e: CancellationException) {
                _state.value = ModelState.NotDownloaded
                throw e
            } catch (e: Exception) {
                _state.value = ModelState.Error(e.message ?: e.javaClass.simpleName, e)
                throw e
            }
        }
    }

    /** Apaga os modelos baixados. */
    suspend fun deleteAll() = mutex.withLock {
        withContext(ioDispatcher) {
            modelsDir.deleteRecursively()
            _state.value = ModelState.NotDownloaded
        }
    }

    private fun fileOf(model: ModelFile) = File(modelsDir, model.relativePath)

    private fun isPresent(model: ModelFile): Boolean {
        val f = fileOf(model)
        return f.isFile && f.length() == model.sizeBytes
    }

    private fun paths() = SttModelPaths(
        whisper = WhisperModelFiles(
            encoder = fileOf(catalog.whisperEncoder),
            decoder = fileOf(catalog.whisperDecoder),
            tokens = fileOf(catalog.whisperTokens),
        ),
        sileroVad = fileOf(catalog.sileroVad),
    )

    private suspend fun download(model: ModelFile, onProgress: (Long) -> Unit) {
        val target = fileOf(model)
        target.parentFile?.mkdirs()
        val part = File(target.path + ".part")
        part.delete()
        val digest = MessageDigest.getInstance("SHA-256")
        var written = 0L
        try {
            http.open(model.url).use { body ->
                part.outputStream().buffered(BUFFER_SIZE).use { out ->
                    val buffer = ByteArray(BUFFER_SIZE)
                    while (true) {
                        currentCoroutineContext().ensureActive()
                        val n = body.stream.read(buffer)
                        if (n < 0) break
                        out.write(buffer, 0, n)
                        digest.update(buffer, 0, n)
                        written += n
                        if (written > model.sizeBytes) {
                            throw ModelVerificationException(
                                "${model.relativePath}: maior que o esperado (${model.sizeBytes} bytes)",
                            )
                        }
                        onProgress(written)
                    }
                }
            }
            if (written != model.sizeBytes) {
                throw ModelVerificationException(
                    "${model.relativePath}: tamanho $written, esperado ${model.sizeBytes}",
                )
            }
            val sha = digest.digest().toHex()
            if (!sha.equals(model.sha256, ignoreCase = true)) {
                throw ModelVerificationException("${model.relativePath}: SHA-256 não confere")
            }
            target.delete()
            if (!part.renameTo(target)) throw IOException("Falha ao mover ${part.name} para ${target.name}")
        } catch (e: Throwable) {
            part.delete()
            throw e
        }
    }

    companion object {
        private const val BUFFER_SIZE = 64 * 1024

        /** Instância padrão em `filesDir/models`. */
        fun create(context: Context, http: ModelHttpClient = OkHttpModelHttpClient()): ModelStore =
            ModelStore(File(context.applicationContext.filesDir, "models"), http)
    }
}

private fun ByteArray.toHex(): String = joinToString("") { "%02x".format(it) }
