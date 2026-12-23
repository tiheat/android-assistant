package com.tiago.androidassistant.audio.stt

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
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

class ModelStoreTest {

    private lateinit var dir: File

    private val payloads = mapOf(
        "enc" to ByteArray(300_000) { (it % 251).toByte() },
        "dec" to ByteArray(150_000) { (it % 13).toByte() },
        "tok" to "a 1\nb 2\n".toByteArray(),
        "vad" to ByteArray(4_000) { 7 },
    )

    private fun spec(key: String, path: String, sha: String = sha256(payloads.getValue(key))) =
        ModelFile(path, "https://fake/$key", payloads.getValue(key).size.toLong(), sha)

    private val catalog get() = SttModelCatalog(
        whisperEncoder = spec("enc", "whisper/enc.onnx"),
        whisperDecoder = spec("dec", "whisper/dec.onnx"),
        whisperTokens = spec("tok", "whisper/tokens.txt"),
        sileroVad = spec("vad", "vad/silero.onnx"),
    )

    /** Cliente HTTP fake: serve [payloads] por URL e registra as requisições. */
    private inner class FakeHttp(
        private val override: Map<String, ByteArray> = emptyMap(),
        private val failOn: String? = null,
    ) : ModelHttpClient {
        val requests: MutableList<String> = Collections.synchronizedList(mutableListOf())

        override fun open(url: String): DownloadBody {
            requests += url
            val key = url.substringAfterLast('/')
            if (key == failOn) throw IOException("HTTP 404 ao baixar $url")
            val bytes = override[key] ?: payloads.getValue(key)
            return DownloadBody(ByteArrayInputStream(bytes), bytes.size.toLong())
        }
    }

    @Before
    fun setUp() {
        dir = Files.createTempDirectory("models").toFile()
    }

    @After
    fun tearDown() {
        dir.deleteRecursively()
    }

    private fun store(http: ModelHttpClient, cat: SttModelCatalog = catalog) =
        ModelStore(dir, http, cat, Dispatchers.Unconfined)

    @Test
    fun `estado inicial sem arquivos e NotDownloaded`() {
        val store = store(FakeHttp())
        assertEquals(ModelState.NotDownloaded, store.state.value)
        assertNull(store.readyPaths())
    }

    @Test
    fun `ensureReady baixa todos os arquivos e expoe caminhos`() = runBlocking {
        val http = FakeHttp()
        val store = store(http)

        val paths = store.ensureReady()

        assertEquals(File(dir, "whisper/enc.onnx"), paths.whisper.encoder)
        assertEquals(File(dir, "whisper/dec.onnx"), paths.whisper.decoder)
        assertEquals(File(dir, "whisper/tokens.txt"), paths.whisper.tokens)
        assertEquals(File(dir, "vad/silero.onnx"), paths.sileroVad)
        assertArrayEquals(payloads["enc"], paths.whisper.encoder.readBytes())
        assertArrayEquals(payloads["vad"], paths.sileroVad.readBytes())
        assertEquals(ModelState.Ready(paths), store.state.value)
        assertEquals(4, http.requests.size)
        assertTrue(dir.walk().none { it.name.endsWith(".part") })
    }

    @Test
    fun `segunda chamada nao baixa de novo e nova instancia ja nasce Ready`() = runBlocking {
        val http = FakeHttp()
        store(http).ensureReady()
        http.requests.clear()

        val again = store(http)
        assertTrue(again.state.value is ModelState.Ready)
        again.ensureReady()
        assertTrue(http.requests.isEmpty())
    }

    @Test
    fun `baixa apenas o que falta ou esta com tamanho errado`() = runBlocking {
        val http = FakeHttp()
        store(http).ensureReady()
        File(dir, "whisper/dec.onnx").writeBytes(ByteArray(10))
        File(dir, "vad/silero.onnx").delete()
        http.requests.clear()

        val store = store(http)
        assertEquals(ModelState.NotDownloaded, store.state.value)
        store.ensureReady()

        assertEquals(setOf("https://fake/dec", "https://fake/vad"), http.requests.toSet())
        assertArrayEquals(payloads["dec"], File(dir, "whisper/dec.onnx").readBytes())
    }

    @Test
    fun `progresso e monotono e termina no total`() = runBlocking {
        // Amostra o estado a cada leitura do corpo (StateFlow conflaciona para coletores).
        val seen = mutableListOf<ModelState>()
        lateinit var store: ModelStore
        val http = ModelHttpClient { url ->
            val bytes = payloads.getValue(url.substringAfterLast('/'))
            val inner = ByteArrayInputStream(bytes)
            val stream = object : InputStream() {
                override fun read(): Int = inner.read()
                override fun read(b: ByteArray, off: Int, len: Int): Int {
                    seen += store.state.value
                    return inner.read(b, off, minOf(len, 10_000))
                }
            }
            DownloadBody(stream, bytes.size.toLong())
        }
        store = store(http)

        store.ensureReady()
        seen += store.state.value

        val downloading = seen.filterIsInstance<ModelState.Downloading>()
        assertTrue("esperava estados Downloading", downloading.isNotEmpty())
        val bytes = downloading.map { it.downloadedBytes }
        assertEquals(bytes.sorted(), bytes)
        assertEquals(catalog.totalBytes, downloading.last().downloadedBytes)
        assertEquals(1f, downloading.last().progress)
        assertTrue(seen.last() is ModelState.Ready)
    }

    @Test
    fun `sha divergente apaga o arquivo e publica Error`() = runBlocking {
        val bad = catalog.copy(whisperTokens = spec("tok", "whisper/tokens.txt", sha = "00".repeat(32)))
        val store = store(FakeHttp(), bad)

        try {
            store.ensureReady()
            fail("esperava ModelVerificationException")
        } catch (e: ModelVerificationException) {
            assertTrue(e.message!!.contains("SHA-256"))
        }
        val state = store.state.value
        assertTrue(state is ModelState.Error)
        assertFalse(File(dir, "whisper/tokens.txt").exists())
        assertFalse(File(dir, "whisper/tokens.txt.part").exists())
        // Erro continua visível no refresh enquanto o arquivo falta.
        assertTrue(store.refresh() is ModelState.Error)
    }

    @Test
    fun `tamanho divergente falha`() = runBlocking {
        val store = store(FakeHttp(override = mapOf("vad" to ByteArray(10))))
        try {
            store.ensureReady()
            fail("esperava ModelVerificationException")
        } catch (e: ModelVerificationException) {
            assertTrue(e.message!!.contains("tamanho"))
        }
        assertTrue(store.state.value is ModelState.Error)
    }

    @Test
    fun `corpo maior que o esperado e cortado`() = runBlocking {
        val store = store(FakeHttp(override = mapOf("vad" to ByteArray(1_000_000))))
        try {
            store.ensureReady()
            fail("esperava ModelVerificationException")
        } catch (e: ModelVerificationException) {
            assertTrue(e.message!!.contains("maior"))
        }
    }

    @Test
    fun `falha de rede vira Error e nova tentativa recupera`() = runBlocking {
        val store = store(FakeHttp(failOn = "dec"))
        try {
            store.ensureReady()
            fail("esperava IOException")
        } catch (e: IOException) {
            assertTrue(e.message!!.contains("404"))
        }
        val err = store.state.value as ModelState.Error
        assertTrue(err.message.contains("404"))

        val retry = ModelStore(dir, FakeHttp(), catalog, Dispatchers.Unconfined)
        retry.ensureReady()
        assertTrue(retry.state.value is ModelState.Ready)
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
                    val n = minOf(len, 1000, bytes.size - pos)
                    System.arraycopy(bytes, pos, b, off, n)
                    pos += n
                    return n
                }
            }
            DownloadBody(stream, bytes.size.toLong())
        }
        val store = ModelStore(dir, http, catalog, Dispatchers.IO)

        val job = async(Dispatchers.IO) { store.ensureReady() }
        withTimeout(5_000) { started.await() }
        job.cancel()
        release.complete(Unit)
        try {
            job.await()
            fail("esperava cancelamento")
        } catch (_: kotlinx.coroutines.CancellationException) {
        }

        assertEquals(ModelState.NotDownloaded, store.state.value)
        assertTrue(dir.walk().none { it.isFile })
    }

    @Test
    fun `chamadas concorrentes baixam uma vez so`() = runBlocking {
        val http = FakeHttp()
        val store = ModelStore(dir, http, catalog, Dispatchers.IO)
        val a = async(Dispatchers.IO) { store.ensureReady() }
        val b = async(Dispatchers.IO) { store.ensureReady() }
        assertEquals(a.await(), b.await())
        assertEquals(4, http.requests.size)
    }

    @Test
    fun `arquivo corrompido com o mesmo tamanho e detectado e baixado de novo`() = runBlocking {
        val http = FakeHttp()
        val store = store(http)
        store.ensureReady()
        val enc = File(dir, "whisper/enc.onnx")
        val corrupted = payloads.getValue("enc").copyOf().also { it[0] = (it[0].toInt() xor 0xFF).toByte() }
        enc.writeBytes(corrupted)
        http.requests.clear()

        assertTrue(store.discardIfCorrupt())
        assertEquals(ModelState.NotDownloaded, store.state.value)

        store.ensureReady()
        assertEquals(listOf("https://fake/enc"), http.requests)
        assertArrayEquals(payloads.getValue("enc"), enc.readBytes())
        assertTrue(store.state.value is ModelState.Ready)
    }

    @Test
    fun `conjunto integro nao e apagado na recuperacao`() = runBlocking {
        val store = store(FakeHttp())
        val paths = store.ensureReady()

        assertFalse(store.discardIfCorrupt())
        assertTrue(paths.whisper.encoder.isFile)
        assertEquals(ModelState.Ready(paths), store.state.value)
    }

    @Test
    fun `falha ao apagar arquivo corrompido nao conta como recuperacao`() = runBlocking {
        val store = store(FakeHttp())
        store.ensureReady()
        val enc = File(dir, "whisper/enc.onnx")
        val corrupted = payloads.getValue("enc").copyOf().also { it[0] = (it[0].toInt() xor 0xFF).toByte() }
        enc.writeBytes(corrupted)
        val parent = enc.parentFile!!
        assertTrue(parent.setWritable(false))
        try {
            assertFalse("delete falhou: não deve contar remoção", store.discardIfCorrupt())
            assertTrue("arquivo continua no disco", enc.exists())
            assertTrue(store.state.value is ModelState.Ready)
        } finally {
            parent.setWritable(true)
        }
    }

    @Test
    fun `deleteAll remove os modelos`() = runBlocking {
        val store = store(FakeHttp())
        store.ensureReady()
        store.deleteAll()
        assertSame(ModelState.NotDownloaded, store.state.value)
        assertFalse(dir.exists())
    }

    @Test
    fun `catalogo padrao aponta para os arquivos confirmados`() {
        val c = SttModelCatalog.DEFAULT
        assertEquals(4, c.all.size)
        assertTrue(c.whisperEncoder.url.endsWith("/tiny-encoder.int8.onnx"))
        assertTrue(c.whisperDecoder.url.endsWith("/tiny-decoder.int8.onnx"))
        assertTrue(c.whisperTokens.url.endsWith("/tiny-tokens.txt"))
        assertTrue(c.sileroVad.url.endsWith("/silero_vad.onnx"))
        assertTrue(c.all.all { it.url.startsWith("https://") && it.sha256.length == 64 })
        assertEquals(104_253_757L, c.totalBytes)
    }

    private fun sha256(bytes: ByteArray): String =
        MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }
}
