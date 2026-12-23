package com.tiago.androidassistant.audio.wake

import com.tiago.androidassistant.audio.stt.DownloadBody
import com.tiago.androidassistant.audio.stt.ModelFile
import com.tiago.androidassistant.audio.stt.ModelHttpClient
import com.tiago.androidassistant.audio.stt.ModelVerificationException
import com.tiago.androidassistant.audio.stt.SttModelCatalog
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Before
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.nio.file.Files
import java.security.MessageDigest
import java.util.Collections

class OwwModelStoreTest {

    private lateinit var dir: File

    private val payloads = mapOf(
        "mel" to ByteArray(120_000) { (it % 251).toByte() },
        "emb" to ByteArray(80_000) { (it % 17).toByte() },
        "hey" to ByteArray(40_000) { (it % 7).toByte() },
    )

    private fun spec(key: String, path: String, sha: String = sha256(payloads.getValue(key))) =
        ModelFile(path, "https://fake/$key", payloads.getValue(key).size.toLong(), sha)

    private val catalog get() = OwwModelCatalog(
        melspectrogram = spec("mel", "oww/mel.onnx"),
        embedding = spec("emb", "oww/emb.onnx"),
        wakeWord = spec("hey", "oww/hey.onnx"),
    )

    private inner class FakeHttp(
        private val override: Map<String, ByteArray> = emptyMap(),
        private val failOn: String? = null,
    ) : ModelHttpClient {
        val requests: MutableList<String> = Collections.synchronizedList(mutableListOf())

        override fun open(url: String): DownloadBody {
            requests += url
            val key = url.substringAfterLast('/')
            if (key == failOn) throw IOException("HTTP 503 ao baixar $url")
            val bytes = override[key] ?: payloads.getValue(key)
            return DownloadBody(ByteArrayInputStream(bytes), bytes.size.toLong())
        }
    }

    @Before
    fun setUp() {
        dir = Files.createTempDirectory("oww-store").toFile()
    }

    @After
    fun tearDown() {
        dir.deleteRecursively()
    }

    private fun store(http: ModelHttpClient, cat: OwwModelCatalog = catalog) =
        OwwModelStore(dir, http, cat, Dispatchers.Unconfined)

    @Test
    fun `estado inicial sem arquivos e NotDownloaded`() {
        val store = store(FakeHttp())
        assertEquals(OwwModelState.NotDownloaded, store.state.value)
        assertSame(OwwModelState.NotDownloaded, store.refresh())
    }

    @Test
    fun `ensureReady baixa os tres modelos e expoe caminhos`() = runBlocking {
        val http = FakeHttp()
        val store = store(http)

        val files = store.ensureReady()

        assertEquals(File(dir, "oww/mel.onnx"), files.melspectrogram)
        assertEquals(File(dir, "oww/emb.onnx"), files.embedding)
        assertEquals(File(dir, "oww/hey.onnx"), files.wakeWord)
        assertArrayEquals(payloads["mel"], files.melspectrogram.readBytes())
        assertArrayEquals(payloads["emb"], files.embedding.readBytes())
        assertArrayEquals(payloads["hey"], files.wakeWord.readBytes())
        assertEquals(OwwModelState.Ready(files), store.state.value)
        assertEquals(setOf("https://fake/mel", "https://fake/emb", "https://fake/hey"), http.requests.toSet())
        assertTrue(dir.walk().none { it.name.endsWith(".part") })
    }

    @Test
    fun `segunda chamada nao baixa de novo e nova instancia ja nasce Ready`() = runBlocking {
        val http = FakeHttp()
        store(http).ensureReady()
        http.requests.clear()

        val again = store(http)
        assertTrue(again.state.value is OwwModelState.Ready)
        again.ensureReady()
        assertTrue(http.requests.isEmpty())
        assertTrue(again.refresh() is OwwModelState.Ready)
    }

    @Test
    fun `baixa apenas o que falta ou esta com tamanho errado`() = runBlocking {
        val http = FakeHttp()
        store(http).ensureReady()
        File(dir, "oww/emb.onnx").writeBytes(ByteArray(10))
        File(dir, "oww/hey.onnx").delete()
        http.requests.clear()

        val store = store(http)
        assertEquals(OwwModelState.NotDownloaded, store.state.value)
        store.ensureReady()

        assertEquals(setOf("https://fake/emb", "https://fake/hey"), http.requests.toSet())
        assertArrayEquals(payloads["emb"], File(dir, "oww/emb.onnx").readBytes())
        assertArrayEquals(payloads["hey"], File(dir, "oww/hey.onnx").readBytes())
    }

    @Test
    fun `progresso e monotono e termina no total`() = runBlocking {
        val seen = mutableListOf<Long>()
        lateinit var store: OwwModelStore
        val http = ModelHttpClient { url ->
            val bytes = payloads.getValue(url.substringAfterLast('/'))
            val inner = ByteArrayInputStream(bytes)
            val stream = object : InputStream() {
                override fun read(): Int = inner.read()
                override fun read(b: ByteArray, off: Int, len: Int): Int {
                    (store.state.value as? OwwModelState.Downloading)?.let { seen += it.downloadedBytes }
                    return inner.read(b, off, minOf(len, 5_000))
                }
            }
            DownloadBody(stream, bytes.size.toLong())
        }
        store = store(http)

        store.ensureReady()

        assertTrue("esperava estados Downloading", seen.isNotEmpty())
        assertEquals(seen.sorted(), seen)
        assertEquals(catalog.totalBytes, seen.last())
        assertTrue(store.state.value is OwwModelState.Ready)
    }

    @Test
    fun `sha divergente apaga parcial e mantem Error no refresh`() = runBlocking {
        val bad = catalog.copy(embedding = spec("emb", "oww/emb.onnx", sha = "00".repeat(32)))
        val store = store(FakeHttp(), bad)

        try {
            store.ensureReady()
            fail("esperava ModelVerificationException")
        } catch (e: ModelVerificationException) {
            assertTrue(e.message!!.contains("SHA-256"))
        }
        assertTrue(store.state.value is OwwModelState.Error)
        assertFalse(File(dir, "oww/emb.onnx").exists())
        assertFalse(File(dir, "oww/emb.onnx.part").exists())
        // O erro continua visível no refresh enquanto o arquivo falta.
        assertTrue(store.refresh() is OwwModelState.Error)
    }

    @Test
    fun `tamanho divergente falha e nao deixa arquivo`() = runBlocking {
        val store = store(FakeHttp(override = mapOf("hey" to ByteArray(10))))
        try {
            store.ensureReady()
            fail("esperava ModelVerificationException")
        } catch (e: ModelVerificationException) {
            assertTrue(e.message!!.contains("tamanho"))
        }
        assertTrue(store.state.value is OwwModelState.Error)
        assertFalse(File(dir, "oww/hey.onnx").exists())
        assertFalse(File(dir, "oww/hey.onnx.part").exists())
    }

    @Test
    fun `falha de rede vira Error e nova tentativa recupera`() = runBlocking {
        val store = store(FakeHttp(failOn = "emb"))
        try {
            store.ensureReady()
            fail("esperava IOException")
        } catch (e: IOException) {
            assertTrue(e.message!!.contains("503"))
        }
        val err = store.state.value as OwwModelState.Error
        assertTrue(err.message.contains("503"))
        assertFalse(File(dir, "oww/emb.onnx").exists())
        assertFalse(File(dir, "oww/emb.onnx.part").exists())
        assertTrue(File(dir, "oww/mel.onnx").exists()) // anteriores ficam

        val retry = OwwModelStore(dir, FakeHttp(), catalog, Dispatchers.Unconfined)
        val files = retry.ensureReady()
        assertArrayEquals(payloads["emb"], files.embedding.readBytes())
        assertTrue(retry.state.value is OwwModelState.Ready)
    }

    @Test
    fun `cancelar durante o download apaga parcial e volta a NotDownloaded`() = runBlocking {
        val started = CompletableDeferred<Unit>()
        val release = CompletableDeferred<Unit>()
        val http = ModelHttpClient { url ->
            val bytes = payloads.getValue(url.substringAfterLast('/'))
            val stream = object : InputStream() {
                var pos = 0
                override fun read(): Int = error("não usado")
                override fun read(b: ByteArray, off: Int, len: Int): Int {
                    if (pos >= 1) {
                        started.complete(Unit)
                        runBlocking { release.await() }
                    }
                    if (pos >= bytes.size) return -1
                    val n = minOf(len, 1_000, bytes.size - pos)
                    System.arraycopy(bytes, pos, b, off, n)
                    pos += n
                    return n
                }
            }
            DownloadBody(stream, bytes.size.toLong())
        }
        val store = OwwModelStore(dir, http, catalog, Dispatchers.IO)

        val job = async(Dispatchers.IO) { store.ensureReady() }
        withTimeout(5_000) { started.await() }
        job.cancel()
        release.complete(Unit)
        try {
            job.await()
            fail("esperava cancelamento")
        } catch (_: CancellationException) {
        }

        assertEquals(OwwModelState.NotDownloaded, store.state.value)
        assertTrue(dir.walk().none { it.isFile })
    }

    @Test
    fun `chamadas concorrentes baixam uma vez so`() = runBlocking {
        val http = FakeHttp()
        val store = OwwModelStore(dir, http, catalog, Dispatchers.IO)
        val a = async(Dispatchers.IO) { store.ensureReady() }
        val b = async(Dispatchers.IO) { store.ensureReady() }
        assertEquals(a.await(), b.await())
        assertEquals(3, http.requests.size)
    }

    @Test
    fun `catalogo padrao fixa release 0_5_1 com hashes e nao colide`() {
        val c = OwwModelCatalog.DEFAULT
        assertEquals(3, c.all.size)
        assertTrue(c.all.all { it.url.startsWith("https://github.com/dscripka/openWakeWord/releases/download/v0.5.1/") })
        assertTrue(c.all.all { it.relativePath.startsWith("oww-0.5.1/") })
        assertTrue(c.all.all { it.url.substringAfterLast('/') == it.relativePath.substringAfterLast('/') })
        assertTrue(c.all.all { it.sha256.matches(Regex("[0-9a-f]{64}")) })
        assertEquals(setOf("melspectrogram.onnx", "embedding_model.onnx", "hey_jarvis_v0.1.onnx"), c.all.map { it.relativePath.substringAfterLast('/') }.toSet())
        assertEquals(3_685_906L, c.totalBytes)

        val others = (SttModelCatalog.DEFAULT.all + KwsModelCatalog.DEFAULT.all).map { it.relativePath }.toSet()
        assertTrue(c.all.none { it.relativePath in others })
    }

    private fun sha256(bytes: ByteArray): String =
        MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }
}
