package com.tiago.androidassistant.audio.wake

import android.content.Context
import com.tiago.androidassistant.audio.stt.ModelFile
import com.tiago.androidassistant.audio.stt.ModelFileSet
import com.tiago.androidassistant.audio.stt.ModelHttpClient
import com.tiago.androidassistant.audio.stt.ModelStore
import com.tiago.androidassistant.audio.stt.OkHttpModelHttpClient
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File

/** Os 3 modelos ONNX do openWakeWord: mel-espectrograma → embedding → classificador da keyword. */
data class OwwModelFiles(
    val melspectrogram: File,
    val embedding: File,
    val wakeWord: File,
)

/**
 * Modelos do openWakeWord (https://github.com/dscripka/openWakeWord), release v0.5.1.
 *
 * Atribuição e licenças: openWakeWord © David Scripka (código Apache-2.0). Os TRÊS modelos
 * pré-treinados usados — `hey_jarvis_v0.1.onnx`, `melspectrogram.onnx` e `embedding_model.onnx` —
 * são **CC BY-NC-SA 4.0** (https://creativecommons.org/licenses/by-nc-sa/4.0/): uso não
 * comercial, com atribuição, e derivados sob a mesma licença, conforme a seção License do README
 * oficial v0.5.1 (https://github.com/dscripka/openWakeWord/blob/v0.5.1/README.md#license);
 * `embedding_model.onnx` deriva do speech_embedding do Google, mas o arquivo distribuído no
 * openWakeWord está sob CC BY-NC-SA 4.0. Por isso NENHUM deles vai no repositório nem no APK: o
 * app baixa em runtime para `filesDir/models/oww-0.5.1` (tamanho + SHA-256 conferidos). Ver
 * THIRD_PARTY_NOTICES.md, app/src/main/assets/licenses/ e README.
 */
data class OwwModelCatalog(
    val melspectrogram: ModelFile,
    val embedding: ModelFile,
    val wakeWord: ModelFile,
) {
    val all: List<ModelFile> get() = listOf(melspectrogram, embedding, wakeWord)
    val totalBytes: Long get() = all.sumOf { it.sizeBytes }

    companion object {
        private const val BASE = "https://github.com/dscripka/openWakeWord/releases/download/v0.5.1"
        private const val DIR = "oww-0.5.1"

        /** "Hey Jarvis" (~3,7 MB no total). */
        val DEFAULT = OwwModelCatalog(
            melspectrogram = ModelFile(
                relativePath = "$DIR/melspectrogram.onnx",
                url = "$BASE/melspectrogram.onnx",
                sizeBytes = 1_087_958,
                sha256 = "ba2b0e0f8b7b875369a2c89cb13360ff53bac436f2895cced9f479fa65eb176f",
            ),
            embedding = ModelFile(
                relativePath = "$DIR/embedding_model.onnx",
                url = "$BASE/embedding_model.onnx",
                sizeBytes = 1_326_578,
                sha256 = "70d164290c1d095d1d4ee149bc5e00543250a7316b59f31d056cff7bd3075c1f",
            ),
            wakeWord = ModelFile(
                relativePath = "$DIR/hey_jarvis_v0.1.onnx",
                url = "$BASE/hey_jarvis_v0.1.onnx",
                sizeBytes = 1_271_370,
                sha256 = "94a13cfe60075b132f6a472e7e462e8123ee70861bc3fb58434a73712ee0d2cb",
            ),
        )
    }
}

sealed interface OwwModelState {
    data object NotDownloaded : OwwModelState

    data class Downloading(val downloadedBytes: Long, val totalBytes: Long) : OwwModelState

    data class Ready(val files: OwwModelFiles) : OwwModelState

    data class Error(val message: String, val cause: Throwable? = null) : OwwModelState
}

/** Download sob demanda dos modelos do openWakeWord; mesma semântica do [KwsModelStore]. */
class OwwModelStore(
    modelsDir: File,
    http: ModelHttpClient = OkHttpModelHttpClient(),
    private val catalog: OwwModelCatalog = OwwModelCatalog.DEFAULT,
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
) {
    private val fileSet = ModelFileSet(modelsDir, catalog.all, http)
    private val mutex = Mutex()
    private val _state = MutableStateFlow<OwwModelState>(OwwModelState.NotDownloaded)
    val state: StateFlow<OwwModelState> = _state.asStateFlow()

    init {
        refresh()
    }

    fun refresh(): OwwModelState {
        val current = _state.value
        if (current is OwwModelState.Downloading) return current
        val next = if (fileSet.allPresent()) OwwModelState.Ready(files()) else OwwModelState.NotDownloaded
        if (!(current is OwwModelState.Error && next is OwwModelState.NotDownloaded)) _state.value = next
        return _state.value
    }

    suspend fun ensureReady(downloadGuard: (() -> Unit)? = null): OwwModelFiles = mutex.withLock {
        withContext(ioDispatcher) {
            if (fileSet.allPresent()) {
                return@withContext files().also { _state.value = OwwModelState.Ready(it) }
            }
            _state.value = OwwModelState.Downloading(fileSet.presentBytes(), fileSet.totalBytes)
            try {
                fileSet.downloadMissing(downloadGuard) { done, total ->
                    _state.value = OwwModelState.Downloading(done, total)
                }
                files().also { _state.value = OwwModelState.Ready(it) }
            } catch (e: CancellationException) {
                _state.value = OwwModelState.NotDownloaded
                throw e
            } catch (e: Exception) {
                _state.value = OwwModelState.Error(e.message ?: e.javaClass.simpleName, e)
                throw e
            }
        }
    }

    /**
     * Recuperação para falha de carga nativa: confere o SHA-256 do conjunto uma vez e
     * apaga o que divergir do catálogo. Devolve `true` se algo foi removido.
     */
    suspend fun discardIfCorrupt(): Boolean = mutex.withLock {
        withContext(ioDispatcher) {
            val removed = fileSet.discardCorruptFiles()
            if (removed) _state.value = OwwModelState.NotDownloaded
            removed
        }
    }

    private fun files() = OwwModelFiles(
        melspectrogram = fileSet.fileOf(catalog.melspectrogram),
        embedding = fileSet.fileOf(catalog.embedding),
        wakeWord = fileSet.fileOf(catalog.wakeWord),
    )

    companion object {
        fun create(context: Context, http: ModelHttpClient = OkHttpModelHttpClient()): OwwModelStore =
            OwwModelStore(ModelStore.modelsDir(context), http)
    }
}
