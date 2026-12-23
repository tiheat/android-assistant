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
 * Conjunto de [ModelFile]s em [modelsDir]: verificação no disco e download com
 * tamanho + SHA-256. Sem estado próprio; reutilizado por [ModelStore] (STT/VAD) e
 * pelo `KwsModelStore` e pelo `OwwModelStore` (wake word), que compartilham `filesDir/models`.
 *
 * - Download vai para `<arquivo>.part` e só é renomeado depois de verificado.
 * - Divergência de tamanho/hash apaga o `.part` e lança [ModelVerificationException].
 * - Bloqueante: chame [downloadMissing] num dispatcher de IO.
 */
class ModelFileSet(
    val modelsDir: File,
    val files: List<ModelFile>,
    private val http: ModelHttpClient,
) {
    val totalBytes: Long get() = files.sumOf { it.sizeBytes }

    fun fileOf(model: ModelFile): File = File(modelsDir, model.relativePath)

    /** Verificação rápida: existe e tem o tamanho esperado (o hash é checado no download). */
    fun isPresent(model: ModelFile): Boolean {
        val f = fileOf(model)
        return f.isFile && f.length() == model.sizeBytes
    }

    fun allPresent(): Boolean = files.all(::isPresent)

    fun missing(): List<ModelFile> = files.filterNot(::isPresent)

    fun presentBytes(): Long = files.filter(::isPresent).sumOf { it.sizeBytes }

    /**
     * Recuperação de modelo corrompido com tamanho certo (falha de carga nativa): confere
     * o SHA-256 de cada arquivo presente uma vez e tenta apagar os que divergirem do catálogo.
     * Devolve `true` só se algum arquivo foi efetivamente removido; se a exclusão falhar,
     * o arquivo continua no disco e o retorno é `false`. Conjunto íntegro ou incompleto
     * também devolve `false` (o download normal já trata os ausentes).
     */
    fun discardCorruptFiles(): Boolean {
        if (!allPresent()) return false
        var removed = false
        for (model in files) {
            val f = fileOf(model)
            val intact = runCatching {
                fileSha256(f).equals(model.sha256, ignoreCase = true)
            }.getOrDefault(false)
            if (!intact) {
                // Só conta como removido se o arquivo saiu de fato do disco.
                val deleted = f.delete()
                File(f.path + ".part").delete()
                if (deleted || !f.exists()) removed = true
            }
        }
        return removed
    }

    /**
     * Baixa o que falta; [onProgress] recebe (bytes prontos, total) a cada bloco.
     * Cancelar a coroutine apaga o `.part` do arquivo em curso.
     */
    suspend fun downloadMissing(
        guard: (() -> Unit)? = null,
        onProgress: (downloaded: Long, total: Long) -> Unit,
    ) {
        val total = totalBytes
        var done = presentBytes()
        for (file in missing()) {
            guard?.invoke()
            val base = done
            download(file, guard) { written -> onProgress(base + written, total) }
            done += file.sizeBytes
            onProgress(done, total)
        }
    }

    /**
     * Apaga só os arquivos deste conjunto (e `.part`), depois os diretórios que
     * ficaram vazios até [modelsDir] inclusive — não toca nos modelos de outros conjuntos.
     */
    fun deleteFiles() {
        val dirs = linkedSetOf<File>()
        for (model in files) {
            val f = fileOf(model)
            f.delete()
            File(f.path + ".part").delete()
            var parent = f.parentFile
            while (parent != null && parent.startsWith(modelsDir)) {
                dirs += parent
                if (parent == modelsDir) break
                parent = parent.parentFile
            }
        }
        // Mais profundos primeiro; delete() falha (e não faz nada) se o diretório não está vazio.
        dirs.sortedByDescending { it.path.length }.forEach { it.delete() }
    }

    private suspend fun download(model: ModelFile, guard: (() -> Unit)?, onProgress: (Long) -> Unit) {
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
                        // Recheca a rede a cada bloco: Wi-Fi→4G no meio do download aborta,
                        // o catch apaga o .part e o loader devolve ModelLoadException.
                        guard?.invoke()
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

    private companion object {
        const val BUFFER_SIZE = 64 * 1024

        fun fileSha256(file: File): String {
            val digest = MessageDigest.getInstance("SHA-256")
            file.inputStream().buffered(BUFFER_SIZE).use { input ->
                val buffer = ByteArray(BUFFER_SIZE)
                while (true) {
                    val n = input.read(buffer)
                    if (n < 0) break
                    digest.update(buffer, 0, n)
                }
            }
            return digest.digest().toHex()
        }
    }
}

/**
 * Baixa sob demanda (1ª execução) os modelos de STT/VAD para `filesDir/models`.
 *
 * - Verificação rápida ([refresh]): arquivo existe e tem o tamanho esperado.
 * - Após o download: tamanho + SHA-256; divergência apaga o arquivo e vira [ModelState.Error].
 * - Download vai para `<arquivo>.part` e só é renomeado depois de verificado.
 * - Cancelar a coroutine de [ensureReady] apaga o `.part` e volta para [ModelState.NotDownloaded].
 */
class ModelStore(
    modelsDir: File,
    http: ModelHttpClient = OkHttpModelHttpClient(),
    private val catalog: SttModelCatalog = SttModelCatalog.DEFAULT,
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
) {
    private val fileSet = ModelFileSet(modelsDir, catalog.all, http)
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
        val next = if (fileSet.allPresent()) ModelState.Ready(paths()) else ModelState.NotDownloaded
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
    suspend fun ensureReady(downloadGuard: (() -> Unit)? = null): SttModelPaths = mutex.withLock {
        withContext(ioDispatcher) {
            if (fileSet.allPresent()) {
                return@withContext paths().also { _state.value = ModelState.Ready(it) }
            }
            _state.value = ModelState.Downloading(fileSet.presentBytes(), fileSet.totalBytes)
            try {
                fileSet.downloadMissing(downloadGuard) { done, total ->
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

    /**
     * Recuperação para falha de carga nativa: confere o SHA-256 do conjunto uma vez e
     * tenta apagar o que divergir do catálogo. Devolve `true` só se algo foi removido.
     */
    suspend fun discardIfCorrupt(): Boolean = mutex.withLock {
        withContext(ioDispatcher) {
            val removed = fileSet.discardCorruptFiles()
            if (removed) _state.value = ModelState.NotDownloaded
            removed
        }
    }

    /**
     * Apaga os modelos de STT/VAD baixados. Os de outros conjuntos no mesmo
     * diretório (ex.: wake word) são preservados.
     */
    suspend fun deleteAll() = mutex.withLock {
        withContext(ioDispatcher) {
            fileSet.deleteFiles()
            _state.value = ModelState.NotDownloaded
        }
    }

    private fun paths() = SttModelPaths(
        whisper = WhisperModelFiles(
            encoder = fileSet.fileOf(catalog.whisperEncoder),
            decoder = fileSet.fileOf(catalog.whisperDecoder),
            tokens = fileSet.fileOf(catalog.whisperTokens),
        ),
        sileroVad = fileSet.fileOf(catalog.sileroVad),
    )

    companion object {
        /** Diretório compartilhado dos modelos baixados: `filesDir/models`. */
        fun modelsDir(context: Context): File = File(context.applicationContext.filesDir, "models")

        /** Instância padrão em `filesDir/models`. */
        fun create(context: Context, http: ModelHttpClient = OkHttpModelHttpClient()): ModelStore =
            ModelStore(modelsDir(context), http)
    }
}

private fun ByteArray.toHex(): String = joinToString("") { "%02x".format(it) }
