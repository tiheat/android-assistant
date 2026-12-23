package com.tiago.androidassistant.audio

import com.tiago.androidassistant.e2e.Full
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.tiago.androidassistant.audio.stt.ModelState
import com.tiago.androidassistant.audio.stt.ModelStore
import com.tiago.androidassistant.audio.stt.SttModelCatalog
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Download real dos modelos (rede do device) com verificação de tamanho + SHA-256.
 * Por padrão só baixa o que falta; `-e forceDownload true` apaga e baixa tudo (~104 MB).
 */
@Full
@RunWith(AndroidJUnit4::class)
class ModelDownloadDeviceTest {

    @Test
    fun downloadRealVerificaShaEExpoeCaminhos() = runBlocking {
        val force = InstrumentationRegistry.getArguments().getString("forceDownload") == "true"
        val store = ModelStore.create(targetContext)
        if (force) {
            store.deleteAll()
            log("forceDownload: modelos apagados")
        }
        log("estado inicial: ${store.state.value::class.simpleName}")

        var lastDecile = -1
        val progressJob = launch(Dispatchers.Default) {
            store.state.collect { s ->
                if (s is ModelState.Downloading) {
                    val d = (s.progress * 10).toInt()
                    if (d != lastDecile) {
                        lastDecile = d
                        log("download ${d * 10}% (${s.downloadedBytes / 1_000_000}/${s.totalBytes / 1_000_000} MB)")
                    }
                }
            }
        }
        val (paths, ms) = timed("ensureReady (download+sha256)") { store.ensureReady() }
        progressJob.cancel()

        val total = SttModelCatalog.DEFAULT.totalBytes
        if (force) log("throughput: ${"%.1f".format(total / 1e6 / (ms / 1000.0))} MB/s")
        assertTrue(store.state.value is ModelState.Ready)
        val files = listOf(paths.whisper.encoder, paths.whisper.decoder, paths.whisper.tokens, paths.sileroVad)
        SttModelCatalog.DEFAULT.all.zip(files).forEach { (spec, f) ->
            assertEquals(spec.sizeBytes, f.length())
            log("ok ${f.absolutePath} ${f.length()} bytes")
        }
        assertTrue(files.none { java.io.File(it.path + ".part").exists() })
    }
}
