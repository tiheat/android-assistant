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
import com.tiago.androidassistant.audio.wake.OwwModelCatalog
import com.tiago.androidassistant.audio.wake.OwwModelStore
import com.tiago.androidassistant.audio.stt.DownloadBody
import java.io.ByteArrayInputStream
import java.security.MessageDigest
import com.tiago.androidassistant.audio.wake.WakeWordDetection
import com.tiago.androidassistant.audio.wake.WakeWordDetector
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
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

    private val dummy = ByteArray(3)
    private val dummySha = MessageDigest.getInstance("SHA-256").digest(dummy).joinToString("") { "%02x".format(it) }
    private fun file(path: String) = ModelFile(path, "http://nao.usar/$path", dummy.size.toLong(), dummySha)

    /** Stores com modelos minúsculos já "baixados" (só existência + tamanho contam). */
    private fun loader(
        networkStatus: NetworkStatus = NetworkStatus.Unmetered,
        vadFactory: (File) -> VoiceActivityDetector = { VoiceActivityDetector(vad) },
        recognizerFactory: () -> SpeechRecognizer = { recognizer },
    ): SherpaVoiceEngineLoader {
        val dir = tmp.newFolder("models")
        val stt = SttModelCatalog(file("w/enc"), file("w/dec"), file("w/tok"), file("v/vad"))
        val kws = KwsModelCatalog(file("k/enc"), file("k/dec"), file("k/join"), file("k/tok"))
        (stt.all + kws.all).forEach { File(dir, it.relativePath).apply { parentFile!!.mkdirs() }.writeBytes(dummy) }
        val http = ModelHttpClient { throw IOException("sem rede no teste") }
        return SherpaVoiceEngineLoader(
            sttModels = ModelStore(dir, http, stt),
            kwsModels = KwsModelStore(dir, http, kws),
            keywordsFile = { File(dir, "keywords.txt") },
            kwsBytes = kws.totalBytes,
            sttBytes = stt.totalBytes,
            wakeFactory = { wake },
            vadFactory = vadFactory,
            recognizerFactory = { recognizerFactory() },
            networkStatus = networkStatus,
        )
    }

    @Test
    fun `carrega cada motor por etapa sem baixar nada`() = runBlocking {
        val l = loader()
        var progress: Float? = -1f
        l.ensureModels({ progress = it }, ModelDownloadMode.ALLOW_METERED)
        assertNull("nada a baixar: só sinaliza carga", progress)
        assertSame(wake, l.loadWake())
        assertSame(recognizer, l.loadRecognizer())
        l.loadVad().close()
        assertTrue(vad.closed)
        assertFalse(wake.closed || recognizer.closed)
    }

    @Test
    fun `falha nativa vira ModelLoadException`() = runBlocking {
        val l = loader { throw UnsatisfiedLinkError("libsherpa") }
        try {
            l.loadRecognizer()
            fail("esperava ModelLoadException")
        } catch (e: ModelLoadException) {
            assertTrue(e.message!!.contains("Whisper"))
        }
    }

    @Test
    fun `modelo corrompido com tamanho certo e baixado de novo e carregado uma vez`() = runBlocking {
        val dir = tmp.newFolder("recovery")
        val payload = ByteArray(3) { 9 }
        val sha = MessageDigest.getInstance("SHA-256").digest(payload).joinToString("") { "%02x".format(it) }
        fun real(path: String) = ModelFile(path, "http://x/$path", payload.size.toLong(), sha)
        val stt = SttModelCatalog(real("w/enc"), real("w/dec"), real("w/tok"), real("v/vad"))
        val kws = KwsModelCatalog(file("k/enc"), file("k/dec"), file("k/join"), file("k/tok"))
        stt.all.forEach { File(dir, it.relativePath).apply { parentFile!!.mkdirs() }.writeBytes(payload) }
        File(dir, "w/dec").writeBytes(ByteArray(payload.size) { 1 }) // mesmo tamanho, hash errado
        val requested = mutableListOf<String>()
        val http = ModelHttpClient { url ->
            requested += url
            DownloadBody(ByteArrayInputStream(payload), payload.size.toLong())
        }
        var attempts = 0
        val l = SherpaVoiceEngineLoader(
            sttModels = ModelStore(dir, http, stt, Dispatchers.Unconfined),
            kwsModels = KwsModelStore(dir, http, kws, Dispatchers.Unconfined),
            keywordsFile = { File(dir, "keywords.txt") },
            kwsBytes = kws.totalBytes,
            sttBytes = stt.totalBytes,
            recognizerFactory = {
                attempts++
                if (attempts == 1) throw IllegalStateException("modelo corrompido")
                recognizer
            },
        )

        assertSame(recognizer, l.loadRecognizer())
        assertEquals(2, attempts)
        assertEquals(listOf("http://x/w/dec"), requested)
        assertArrayEquals(payload, File(dir, "w/dec").readBytes())
    }

    @Test
    fun `cargas saudaveis de VAD e Whisper rodam em paralelo`() = runBlocking {
        val entered = CountDownLatch(2)
        val release = CountDownLatch(1)
        val l = loader(
            recognizerFactory = {
                entered.countDown()
                release.await(2, TimeUnit.SECONDS)
                recognizer
            },
            vadFactory = {
                entered.countDown()
                release.await(2, TimeUnit.SECONDS)
                VoiceActivityDetector(vad)
            },
        )
        val vadLoad = async(Dispatchers.Default) { l.loadVad() }
        val recognizerLoad = async(Dispatchers.Default) { l.loadRecognizer() }
        try {
            assertTrue(
                "VAD e Whisper saudáveis devem carregar em paralelo",
                entered.await(2, TimeUnit.SECONDS),
            )
        } finally {
            release.countDown()
        }
        vadLoad.await().close()
        assertSame(recognizer, recognizerLoad.await())
    }

    @Test
    fun `VAD e Whisper corrompidos carregados em paralelo recuperam juntos`() = runBlocking {
        val dir = tmp.newFolder("concurrent-recovery")
        val payload = ByteArray(3) { 11 }
        val sha = MessageDigest.getInstance("SHA-256").digest(payload).joinToString("") { "%02x".format(it) }
        fun real(path: String) = ModelFile(path, "http://x/$path", payload.size.toLong(), sha)
        val stt = SttModelCatalog(real("w/enc"), real("w/dec"), real("w/tok"), real("v/vad"))
        val kws = KwsModelCatalog(file("k/enc"), file("k/dec"), file("k/join"), file("k/tok"))
        stt.all.forEach { File(dir, it.relativePath).apply { parentFile!!.mkdirs() }.writeBytes(payload) }
        File(dir, "w/dec").writeBytes(ByteArray(payload.size) { 1 }) // mesmo tamanho, hash errado
        File(dir, "v/vad").writeBytes(ByteArray(payload.size) { 2 })
        val requested = mutableListOf<String>()
        val http = ModelHttpClient { url ->
            requested += url
            DownloadBody(ByteArrayInputStream(payload), payload.size.toLong())
        }
        fun intact(file: File) = file.readBytes().contentEquals(payload)
        val l = SherpaVoiceEngineLoader(
            sttModels = ModelStore(dir, http, stt, Dispatchers.Unconfined),
            kwsModels = KwsModelStore(dir, http, kws, Dispatchers.Unconfined),
            keywordsFile = { File(dir, "keywords.txt") },
            kwsBytes = kws.totalBytes,
            sttBytes = stt.totalBytes,
            vadFactory = {
                if (!intact(it)) throw IllegalStateException("VAD corrompido")
                VoiceActivityDetector(vad)
            },
            recognizerFactory = {
                if (!intact(it.decoder)) throw IllegalStateException("Whisper corrompido")
                recognizer
            },
        )

        val vadLoad = async(Dispatchers.Default) { l.loadVad() }
        val recognizerLoad = async(Dispatchers.Default) { l.loadRecognizer() }
        val loadedVad = vadLoad.await()
        val loadedRecognizer = recognizerLoad.await()

        assertSame(recognizer, loadedRecognizer)
        loadedVad.close()
        assertEquals(setOf("http://x/w/dec", "http://x/v/vad"), requested.toSet())
        assertEquals(2, requested.size)
        assertTrue(intact(File(dir, "w/dec")) && intact(File(dir, "v/vad")))
    }

    @Test
    fun `modelo de wake KWS corrompido e recuperado no loadWake`() = runBlocking {
        val dir = tmp.newFolder("kws-recovery")
        val payload = ByteArray(3) { 13 }
        val sha = MessageDigest.getInstance("SHA-256").digest(payload).joinToString("") { "%02x".format(it) }
        fun real(path: String) = ModelFile(path, "http://k/$path", payload.size.toLong(), sha)
        val stt = SttModelCatalog(file("w/enc"), file("w/dec"), file("w/tok"), file("v/vad"))
        val kws = KwsModelCatalog(real("k/enc"), real("k/dec"), real("k/join"), real("k/tok"))
        kws.all.forEach { File(dir, it.relativePath).apply { parentFile!!.mkdirs() }.writeBytes(payload) }
        File(dir, "k/enc").writeBytes(ByteArray(payload.size) { 2 })
        val requested = mutableListOf<String>()
        val http = ModelHttpClient { url ->
            requested += url
            DownloadBody(ByteArrayInputStream(payload), payload.size.toLong())
        }
        val wakeDetector = ClosableWake()
        val l = SherpaVoiceEngineLoader(
            sttModels = ModelStore(dir, http, stt, Dispatchers.Unconfined),
            kwsModels = KwsModelStore(dir, http, kws, Dispatchers.Unconfined),
            keywordsFile = { File(dir, "keywords.txt") },
            kwsBytes = kws.totalBytes,
            sttBytes = stt.totalBytes,
            wakeFactory = { files ->
                if (!files.encoder.readBytes().contentEquals(payload)) {
                    throw IllegalStateException("KWS corrompido")
                }
                wakeDetector
            },
        )

        assertSame(wakeDetector, l.loadWake())
        assertEquals(listOf("http://k/k/enc"), requested)
        assertArrayEquals(payload, File(dir, "k/enc").readBytes())
    }

    @Test
    fun `modelo de wake openWakeWord corrompido e recuperado no loadWake`() = runBlocking {
        val dir = tmp.newFolder("oww-recovery")
        val payload = ByteArray(3) { 17 }
        val sha = MessageDigest.getInstance("SHA-256").digest(payload).joinToString("") { "%02x".format(it) }
        fun real(path: String) = ModelFile(path, "http://o/$path", payload.size.toLong(), sha)
        val stt = SttModelCatalog(file("w/enc"), file("w/dec"), file("w/tok"), file("v/vad"))
        val kws = KwsModelCatalog(file("k/enc"), file("k/dec"), file("k/join"), file("k/tok"))
        val oww = OwwModelCatalog(real("o/mel"), real("o/emb"), real("o/jarvis"))
        oww.all.forEach { File(dir, it.relativePath).apply { parentFile!!.mkdirs() }.writeBytes(payload) }
        File(dir, "o/jarvis").writeBytes(ByteArray(payload.size) { 3 })
        val requested = mutableListOf<String>()
        val http = ModelHttpClient { url ->
            requested += url
            DownloadBody(ByteArrayInputStream(payload), payload.size.toLong())
        }
        val owwWake = ClosableWake()
        val l = SherpaVoiceEngineLoader(
            sttModels = ModelStore(dir, http, stt, Dispatchers.Unconfined),
            kwsModels = KwsModelStore(dir, http, kws, Dispatchers.Unconfined),
            keywordsFile = { File(dir, "keywords.txt") },
            owwModels = OwwModelStore(dir, http, oww, Dispatchers.Unconfined),
            kwsBytes = kws.totalBytes,
            owwBytes = oww.totalBytes,
            sttBytes = stt.totalBytes,
            wakeFactory = { fail("KWS não deveria carregar"); wake },
            owwFactory = { files, _ ->
                if (!files.wakeWord.readBytes().contentEquals(payload)) {
                    throw IllegalStateException("openWakeWord corrompido")
                }
                owwWake
            },
        )

        assertSame(owwWake, l.loadWake())
        assertEquals(listOf("http://o/o/jarvis"), requested)
        assertArrayEquals(payload, File(dir, "o/jarvis").readBytes())
    }

    @Test
    fun `cancelar durante a criacao do Whisper fecha o que foi criado`() = runBlocking {
        val creating = CountDownLatch(1)
        val proceed = CountDownLatch(1)
        val l = loader {
            creating.countDown()
            proceed.await(5, TimeUnit.SECONDS) // criação nativa: não interrompível
            recognizer
        }
        // Como em produção: o controlador roda num dispatcher próprio (1 thread), diferente
        // do dispatcher do loader — a volta do withContext é uma retomada cancelável.
        val load = async(Dispatchers.Default.limitedParallelism(1)) { l.loadRecognizer() }
        assertTrue(creating.await(5, TimeUnit.SECONDS))
        load.cancel() // a interação foi cancelada enquanto o Whisper carregava
        proceed.countDown()
        try {
            load.await()
            fail("load deveria ter sido cancelado")
        } catch (_: CancellationException) {
        }
        assertTrue("Whisper vazou", recognizer.closed)
    }

    private fun meteredLoader(network: NetworkStatus): Pair<SherpaVoiceEngineLoader, MutableList<String>> {
        val dir = tmp.newFolder("metered-${System.nanoTime()}")
        val payload = ByteArray(3) { 7 }
        val sha = MessageDigest.getInstance("SHA-256").digest(payload).joinToString("") { "%02x".format(it) }
        fun real(path: String) = ModelFile(path, "http://x/$path", 3, sha)
        val stt = SttModelCatalog(real("w/enc"), real("w/dec"), real("w/tok"), real("v/vad"))
        val kws = KwsModelCatalog(real("k/enc"), real("k/dec"), real("k/join"), real("k/tok"))
        val requested = mutableListOf<String>()
        val http = ModelHttpClient { url ->
            requested += url
            DownloadBody(ByteArrayInputStream(payload), payload.size.toLong())
        }
        val loader = SherpaVoiceEngineLoader(
            sttModels = ModelStore(dir, http, stt),
            kwsModels = KwsModelStore(dir, http, kws),
            keywordsFile = { File(dir, "keywords.txt") },
            kwsBytes = kws.totalBytes,
            sttBytes = stt.totalBytes,
            wakeFactory = { wake },
            vadFactory = { VoiceActivityDetector(vad) },
            recognizerFactory = { recognizer },
            networkStatus = network,
        )
        return loader to requested
    }

    @Test
    fun `download automatico em rede medida e adiado sem baixar`() = runBlocking {
        val (l, requested) = meteredLoader(NetworkStatus.Metered)
        assertTrue("faltam modelos novos", l.requiresDownload())
        try {
            l.ensureModels({}, ModelDownloadMode.UNMETERED_ONLY)
            fail("esperava ModelLoadException")
        } catch (e: ModelLoadException) {
            assertTrue(e.message!!.contains("adiado"))
        }
        assertTrue("nada pode ser baixado em 4G: $requested", requested.isEmpty())
        assertTrue(l.requiresDownload())
    }

    @Test
    fun `download manual em rede medida e permitido`() = runBlocking {
        val (l, requested) = meteredLoader(NetworkStatus.Metered)
        l.ensureModels({}, ModelDownloadMode.ALLOW_METERED)
        assertTrue(requested.isNotEmpty())
        assertFalse(l.requiresDownload())
    }

    @Test
    fun `download automatico em rede nao medida segue normalmente`() = runBlocking {
        val (l, requested) = meteredLoader(NetworkStatus.Unmetered)
        l.ensureModels({}, ModelDownloadMode.UNMETERED_ONLY)
        assertTrue(requested.isNotEmpty())
        assertFalse(l.requiresDownload())
    }

    @Test
    fun `rede que vira medida no meio do download aborta e apaga o part`() = runBlocking {
        val dir = tmp.newFolder("mid-download")
        val payload = ByteArray(3) { 7 }
        val sha = MessageDigest.getInstance("SHA-256").digest(payload).joinToString("") { "%02x".format(it) }
        fun real(path: String) = ModelFile(path, "http://x/$path", 3, sha)
        val stt = SttModelCatalog(real("w/enc"), real("w/dec"), real("w/tok"), real("v/vad"))
        val kws = KwsModelCatalog(real("k/enc"), real("k/dec"), real("k/join"), real("k/tok"))
        var metered = false
        val network = NetworkStatus { metered }
        var requests = 0
        val http = ModelHttpClient {
            requests++
            val stream = object : java.io.InputStream() {
                private var sent = false
                override fun read(): Int = -1
                override fun read(b: ByteArray, off: Int, len: Int): Int {
                    if (sent) return -1
                    sent = true
                    metered = true // Wi-Fi caiu para 4G depois do primeiro bloco
                    val n = minOf(len, payload.size)
                    payload.copyInto(b, off, 0, n)
                    return n
                }
            }
            DownloadBody(stream, payload.size.toLong())
        }
        val l = SherpaVoiceEngineLoader(
            sttModels = ModelStore(dir, http, stt),
            kwsModels = KwsModelStore(dir, http, kws),
            keywordsFile = { File(dir, "keywords.txt") },
            kwsBytes = kws.totalBytes,
            sttBytes = stt.totalBytes,
            wakeFactory = { wake },
            vadFactory = { VoiceActivityDetector(vad) },
            recognizerFactory = { recognizer },
            networkStatus = network,
        )
        try {
            l.ensureModels({}, ModelDownloadMode.UNMETERED_ONLY)
            fail("esperava ModelLoadException ao virar rede medida")
        } catch (e: ModelLoadException) {
            assertTrue("mensagem de adiamento: ${e.message}", e.message!!.contains("adiado"))
        }
        assertEquals(1, requests)
        assertTrue(
            "nenhum .part pode sobrar",
            dir.walkTopDown().none { it.name.endsWith(".part") },
        )
        assertTrue(
            "nenhum modelo completo pode sobrar",
            dir.walkTopDown().none { it.isFile },
        )
        assertTrue(l.requiresDownload())
    }

    @Test
    fun `modelos presentes restauram em rede medida sem baixar`() = runBlocking {
        val l = loader(networkStatus = NetworkStatus.Metered)
        assertFalse(l.requiresDownload())
        l.ensureModels({}, ModelDownloadMode.UNMETERED_ONLY)
        assertFalse(l.requiresDownload())
    }

    @Test
    fun `openWakeWord baixa so os modelos dele e o KWS fica de fora`() = runBlocking {
        val dir = tmp.newFolder("oww")
        val payload = ByteArray(3) { 7 }
        val sha = MessageDigest.getInstance("SHA-256").digest(payload).joinToString("") { "%02x".format(it) }
        fun real(path: String) = ModelFile(path, "http://x/$path", 3, sha)
        val stt = SttModelCatalog(file("w/enc"), file("w/dec"), file("w/tok"), file("v/vad"))
        val kws = KwsModelCatalog(file("k/enc"), file("k/dec"), file("k/join"), file("k/tok"))
        val oww = OwwModelCatalog(real("o/mel"), real("o/emb"), real("o/jarvis"))
        stt.all.forEach { File(dir, it.relativePath).apply { parentFile!!.mkdirs() }.writeBytes(ByteArray(3)) }
        val requested = mutableListOf<String>()
        val http = ModelHttpClient { url ->
            requested += url
            DownloadBody(ByteArrayInputStream(payload), payload.size.toLong())
        }
        val owwWake = ClosableWake()
        val l = SherpaVoiceEngineLoader(
            sttModels = ModelStore(dir, http, stt),
            kwsModels = KwsModelStore(dir, http, kws),
            keywordsFile = { File(dir, "keywords.txt") },
            owwModels = OwwModelStore(dir, http, oww, Dispatchers.Unconfined),
            kwsBytes = kws.totalBytes,
            owwBytes = oww.totalBytes,
            sttBytes = stt.totalBytes,
            wakeFactory = { fail("KWS não deveria carregar"); wake },
            owwFactory = { files, _ ->
                assertTrue(files.wakeWord.path.endsWith("o/jarvis"))
                owwWake
            },
            vadFactory = { VoiceActivityDetector(vad) },
            recognizerFactory = { recognizer },
        )
        val progress = mutableListOf<Float?>()
        l.ensureModels({ progress += it }, ModelDownloadMode.ALLOW_METERED)
        assertTrue("só os 3 do openWakeWord: $requested", requested.size == 3 && requested.all { "/o/" in it })
        assertNull(progress.last())
        assertSame(owwWake, l.loadWake())
    }
}
