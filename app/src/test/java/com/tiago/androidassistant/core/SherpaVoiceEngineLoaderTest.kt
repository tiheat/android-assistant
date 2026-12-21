package com.tiago.androidassistant.core

import com.tiago.androidassistant.audio.stt.ModelFile
import com.tiago.androidassistant.audio.stt.ModelHttpClient
import com.tiago.androidassistant.audio.stt.ModelStore
import com.tiago.androidassistant.audio.stt.SpeechRecognizer
import com.tiago.androidassistant.audio.stt.SttModelCatalog
import com.tiago.androidassistant.audio.vad.VadEngine
import com.tiago.androidassistant.audio.vad.VadSegment
import com.tiago.androidassistant.audio.vad.VoiceActivityDetector
import com.tiago.androidassistant.audio.wake.KwsModelCatalog
import com.tiago.androidassistant.audio.wake.KwsModelStore
import com.tiago.androidassistant.audio.wake.WakeWordDetection
import com.tiago.androidassistant.audio.wake.WakeWordDetector
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertFalse
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.io.IOException
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/** A1: cancelar durante a criação dos motores nativos não pode vazá-los. */
@OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
class SherpaVoiceEngineLoaderTest {

    @get:Rule
    val tmp = TemporaryFolder()

    private class ClosableWake : WakeWordDetector {
        var closed = false
        override val detections: SharedFlow<WakeWordDetection> = MutableSharedFlow()
        override fun accept(samples: FloatArray) = emptyList<WakeWordDetection>()
        override fun reset() = Unit
        override fun close() {
            closed = true
        }
    }

    private class ClosableVad : VadEngine {
        var closed = false
        override fun acceptWaveform(samples: FloatArray) = Unit
        override fun isSpeechDetected() = false
        override fun pollSegment(): VadSegment? = null
        override fun flush() = Unit
        override fun reset() = Unit
        override fun close() {
            closed = true
        }
    }

    private class ClosableRecognizer : SpeechRecognizer {
        var closed = false
        override suspend fun transcribe(samples: FloatArray, sampleRate: Int) = ""
        override fun close() {
            closed = true
        }
    }

    private val wake = ClosableWake()
    private val vad = ClosableVad()
    private val recognizer = ClosableRecognizer()
    private val engines = VoiceEngines(wake, VoiceActivityDetector(vad), recognizer)
    private val allClosed get() = wake.closed && vad.closed && recognizer.closed

    private fun file(path: String) = ModelFile(path, "http://nao.usar/$path", 3, "00")

    /** Stores com modelos minúsculos já "baixados" (só existência + tamanho contam). */
    private fun loader(factory: () -> VoiceEngines): SherpaVoiceEngineLoader {
        val dir = tmp.newFolder("models")
        val stt = SttModelCatalog(file("w/enc"), file("w/dec"), file("w/tok"), file("v/vad"))
        val kws = KwsModelCatalog(file("k/enc"), file("k/dec"), file("k/join"), file("k/tok"))
        (stt.all + kws.all).forEach { File(dir, it.relativePath).apply { parentFile!!.mkdirs() }.writeBytes(ByteArray(3)) }
        val http = ModelHttpClient { throw IOException("sem rede no teste") }
        return SherpaVoiceEngineLoader(
            sttModels = ModelStore(dir, http, stt),
            kwsModels = KwsModelStore(dir, http, kws),
            keywordsFile = { File(dir, "keywords.txt") },
            kwsBytes = kws.totalBytes,
            sttBytes = stt.totalBytes,
            engineFactory = { _, _ -> factory() },
        )
    }

    @Test
    fun `carrega e devolve os motores abertos`() = runBlocking {
        val result = loader { engines }.load { }
        assertSame(engines, result)
        assertFalse(wake.closed || vad.closed || recognizer.closed)
    }

    @Test
    fun `cancelar durante a criacao fecha os motores criados`() = runBlocking {
        val creating = CountDownLatch(1)
        val proceed = CountDownLatch(1)
        val l = loader {
            creating.countDown()
            proceed.await(5, TimeUnit.SECONDS) // criação nativa: não interrompível
            engines
        }
        // Como em produção: o controlador roda num dispatcher próprio (1 thread), diferente
        // do dispatcher do loader — a volta do withContext é uma retomada cancelável.
        val load = async(Dispatchers.Default.limitedParallelism(1)) { l.load { } }
        assertTrue(creating.await(5, TimeUnit.SECONDS))
        load.cancel() // o usuário tocou Parar durante "Carregando"
        proceed.countDown()
        try {
            load.await()
            fail("load deveria ter sido cancelado")
        } catch (_: CancellationException) {
        }
        assertTrue("motores vazaram: wake=${wake.closed} vad=${vad.closed} stt=${recognizer.closed}", allClosed)
    }
}
