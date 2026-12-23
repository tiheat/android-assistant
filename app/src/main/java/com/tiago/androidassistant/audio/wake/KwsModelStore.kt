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

/** Caminhos do transducer zipformer2 de KWS exportado para sherpa-onnx. */
data class KwsModelFiles(
    val encoder: File,
    val decoder: File,
    val joiner: File,
    val tokens: File,
)

/**
 * Arquivos do modelo de wake word (sherpa-onnx KWS).
 *
 * Fonte: repositório ModelScope do autor do modelo (pkufool, mantenedor do
 * sherpa-onnx), que serve os arquivos individualmente; o release oficial no GitHub
 * (`kws-models/…tar.bz2`) só tem o tarball. Os sha256 abaixo foram conferidos contra
 * os arquivos extraídos desse tarball (idênticos).
 *
 * Licença declarada no ModelScope: Apache License 2.0 (campo License do modelo). A autoria
 * do upload (pkufool) e a licença não foram verificadas independentemente no repositório —
 * verificar antes de redistribuir ou usar comercialmente. Ver THIRD_PARTY_NOTICES.md.
 */
data class KwsModelCatalog(
    val encoder: ModelFile,
    val decoder: ModelFile,
    val joiner: ModelFile,
    val tokens: ModelFile,
) {
    val all: List<ModelFile> get() = listOf(encoder, decoder, joiner, tokens)
    val totalBytes: Long get() = all.sumOf { it.sizeBytes }

    companion object {
        const val MODEL_NAME = "sherpa-onnx-kws-zipformer-gigaspeech-3.3M-2024-01-01"

        // Commit fixado (HEAD de master em 2026-12-21) para os arquivos não mudarem por baixo.
        private const val BASE =
            "https://www.modelscope.cn/models/pkufool/$MODEL_NAME/resolve/" +
                "1fbfe6c5d370fa6c8d3b85b227133c1e16b19ff9"

        private const val DIR = "kws-gigaspeech-3.3M"

        /**
         * Inglês (GigaSpeech), chunk 16 / left 64. Encoder e joiner INT8; decoder FP32
         * (1 MB; combinação usada nos exemplos do sherpa-onnx). ~6 MB no total.
         */
        val DEFAULT = KwsModelCatalog(
            encoder = ModelFile(
                relativePath = "$DIR/encoder-epoch-12-avg-2-chunk-16-left-64.int8.onnx",
                url = "$BASE/encoder-epoch-12-avg-2-chunk-16-left-64.int8.onnx",
                sizeBytes = 4_807_159,
                sha256 = "1e721676515bcd42a186979733981213c66c80db680e1cc582dfedf3be76e678",
            ),
            decoder = ModelFile(
                relativePath = "$DIR/decoder-epoch-12-avg-2-chunk-16-left-64.onnx",
                url = "$BASE/decoder-epoch-12-avg-2-chunk-16-left-64.onnx",
                sizeBytes = 1_063_189,
                sha256 = "f61ebd3eed3773a44d088d53dfae92dbb6aec4839f4dcaee2d402414741663a3",
            ),
            joiner = ModelFile(
                relativePath = "$DIR/joiner-epoch-12-avg-2-chunk-16-left-64.int8.onnx",
                url = "$BASE/joiner-epoch-12-avg-2-chunk-16-left-64.int8.onnx",
                sizeBytes = 163_380,
                sha256 = "eae9da0c7e1e6c6a3f4cc42d167899c388f6c6701b94cb96320e4f55df79624c",
            ),
            tokens = ModelFile(
                relativePath = "$DIR/tokens.txt",
                url = "$BASE/tokens.txt",
                sizeBytes = 5_006,
                sha256 = "fd2ded4050a55d2b1578870ba8697d02371980217806b7558bd0a5cc60f3ba53",
            ),
        )
    }
}

sealed interface KwsModelState {
    data object NotDownloaded : KwsModelState

    data class Downloading(val downloadedBytes: Long, val totalBytes: Long) : KwsModelState {
        /** 0.0..1.0 */
        val progress: Float
            get() = if (totalBytes <= 0) 0f else (downloadedBytes.toFloat() / totalBytes).coerceIn(0f, 1f)
    }

    data class Ready(val files: KwsModelFiles) : KwsModelState

    data class Error(val message: String, val cause: Throwable? = null) : KwsModelState
}

/**
 * Download sob demanda do modelo de KWS para `filesDir/models/kws-gigaspeech-3.3M`
 * (mesmo diretório e mesma verificação tamanho + SHA-256 do [ModelStore] de STT,
 * via [ModelFileSet]). Mesma semântica de estado do [ModelStore].
 */
class KwsModelStore(
    modelsDir: File,
    http: ModelHttpClient = OkHttpModelHttpClient(),
    private val catalog: KwsModelCatalog = KwsModelCatalog.DEFAULT,
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
) {
    private val fileSet = ModelFileSet(modelsDir, catalog.all, http)
    private val mutex = Mutex()
    private val _state = MutableStateFlow<KwsModelState>(KwsModelState.NotDownloaded)
    val state: StateFlow<KwsModelState> = _state.asStateFlow()

    init {
        refresh()
    }

    /** Reavalia o disco (só existência e tamanho) e atualiza [state]. */
    fun refresh(): KwsModelState {
        val current = _state.value
        if (current is KwsModelState.Downloading) return current
        val next = if (fileSet.allPresent()) KwsModelState.Ready(files()) else KwsModelState.NotDownloaded
        if (!(current is KwsModelState.Error && next is KwsModelState.NotDownloaded)) _state.value = next
        return _state.value
    }

    fun readyFiles(): KwsModelFiles? = (refresh() as? KwsModelState.Ready)?.files

    /** Garante o modelo no disco, baixando o que faltar; lança a falha depois de publicá-la. */
    suspend fun ensureReady(downloadGuard: (() -> Unit)? = null): KwsModelFiles = mutex.withLock {
        withContext(ioDispatcher) {
            if (fileSet.allPresent()) {
                return@withContext files().also { _state.value = KwsModelState.Ready(it) }
            }
            _state.value = KwsModelState.Downloading(fileSet.presentBytes(), fileSet.totalBytes)
            try {
                fileSet.downloadMissing(downloadGuard) { done, total ->
                    _state.value = KwsModelState.Downloading(done, total)
                }
                files().also { _state.value = KwsModelState.Ready(it) }
            } catch (e: CancellationException) {
                _state.value = KwsModelState.NotDownloaded
                throw e
            } catch (e: Exception) {
                _state.value = KwsModelState.Error(e.message ?: e.javaClass.simpleName, e)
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
            if (removed) _state.value = KwsModelState.NotDownloaded
            removed
        }
    }

    /** Apaga só o modelo de KWS (STT/VAD no mesmo diretório ficam). */
    suspend fun deleteAll() = mutex.withLock {
        withContext(ioDispatcher) {
            fileSet.deleteFiles()
            _state.value = KwsModelState.NotDownloaded
        }
    }

    private fun files() = KwsModelFiles(
        encoder = fileSet.fileOf(catalog.encoder),
        decoder = fileSet.fileOf(catalog.decoder),
        joiner = fileSet.fileOf(catalog.joiner),
        tokens = fileSet.fileOf(catalog.tokens),
    )

    companion object {
        fun create(context: Context, http: ModelHttpClient = OkHttpModelHttpClient()): KwsModelStore =
            KwsModelStore(ModelStore.modelsDir(context), http)
    }
}
