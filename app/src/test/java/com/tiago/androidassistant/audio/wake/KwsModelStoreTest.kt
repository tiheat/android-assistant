package com.tiago.androidassistant.audio.wake

import com.tiago.androidassistant.audio.stt.DownloadBody
import com.tiago.androidassistant.audio.stt.ModelFile
import com.tiago.androidassistant.audio.stt.ModelHttpClient
import com.tiago.androidassistant.audio.stt.ModelStore
import com.tiago.androidassistant.audio.stt.SttModelCatalog
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.File
import java.io.IOException
import java.nio.file.Files
import java.security.MessageDigest

class KwsModelStoreTest {

    private lateinit var dir: File

    @Before
    fun setUp() {
        dir = Files.createTempDirectory("kws-store").toFile()
    }

    @After
    fun tearDown() {
        dir.deleteRecursively()
    }

    private val payloads = mapOf(
        "enc" to ByteArray(200_000) { (it % 97).toByte() },
        "dec" to ByteArray(70_000) { (it % 5).toByte() },
        "join" to ByteArray(9_000) { 3 },
        "tok" to "<blk> 0\n▁HE 1\n".toByteArray(),
        "whisper" to ByteArray(1_000) { 1 },
    )

    private fun spec(key: String, path: String) =
        ModelFile(path, "https://fake/$key", payloads.getValue(key).size.toLong(), sha256(payloads.getValue(key)))

    private val catalog = KwsModelCatalog(
        encoder = spec("enc", "kws/enc.onnx"),
        decoder = spec("dec", "kws/dec.onnx"),
        joiner = spec("join", "kws/join.onnx"),
        tokens = spec("tok", "kws/tokens.txt"),
    )

    private class Http(private val payloads: Map<String, ByteArray>, private val failOn: String? = null) :
        ModelHttpClient {
        val requests = mutableListOf<String>()
        override fun open(url: String): DownloadBody {
            requests += url
            val key = url.substringAfterLast('/')
            if (key == failOn) throw IOException("HTTP 500 ao baixar $url")
            val bytes = payloads.getValue(key)
            return DownloadBody(ByteArrayInputStream(bytes), bytes.size.toLong())
        }
    }

    @Test
    fun `baixa, verifica e expoe os caminhos do transducer`() = runBlocking {
        val http = Http(payloads)
        val store = KwsModelStore(dir, http, catalog, Dispatchers.Unconfined)
        assertEquals(KwsModelState.NotDownloaded, store.state.value)

        val files = store.ensureReady()
        assertEquals(File(dir, "kws/enc.onnx"), files.encoder)
        assertEquals(File(dir, "kws/join.onnx"), files.joiner)
        assertEquals(KwsModelState.Ready(files), store.state.value)
        assertEquals(4, http.requests.size)

        // Nova instância já nasce Ready e não baixa de novo.
        val again = KwsModelStore(dir, Http(payloads), catalog, Dispatchers.Unconfined)
        assertTrue(again.state.value is KwsModelState.Ready)
    }

    @Test
    fun `falha de rede vira Error e nao deixa parcial`() = runBlocking {
        val store = KwsModelStore(dir, Http(payloads, failOn = "join"), catalog, Dispatchers.Unconfined)
        runCatching { store.ensureReady() }
        assertTrue(store.state.value is KwsModelState.Error)
        assertFalse(File(dir, "kws/join.onnx.part").exists())
        assertFalse(File(dir, "kws/join.onnx").exists())
        assertTrue(File(dir, "kws/enc.onnx").exists()) // os anteriores ficam
    }

    @Test
    fun `deleteAll do KWS e do STT nao apagam um ao outro`() = runBlocking {
        val http = Http(payloads)
        val kws = KwsModelStore(dir, http, catalog, Dispatchers.Unconfined)
        kws.ensureReady()
        val whisper = spec("whisper", "stt/w.onnx")
        val stt = ModelStore(
            dir,
            http,
            SttModelCatalog(whisper, whisper.copy(relativePath = "stt/d.onnx"), whisper.copy(relativePath = "stt/t.txt"), whisper.copy(relativePath = "stt/v.onnx")),
            Dispatchers.Unconfined,
        )
        stt.ensureReady()

        stt.deleteAll()
        assertFalse(File(dir, "stt").exists())
        assertTrue(kws.refresh() is KwsModelState.Ready)

        kws.deleteAll()
        assertEquals(KwsModelState.NotDownloaded, kws.state.value)
        assertFalse(dir.exists()) // vazio: diretório removido
    }

    @Test
    fun `catalogo padrao aponta para o gigaspeech 3_3M com hashes fixados`() {
        val c = KwsModelCatalog.DEFAULT
        assertEquals(4, c.all.size)
        assertTrue(c.all.all { it.url.startsWith("https://www.modelscope.cn/models/pkufool/${KwsModelCatalog.MODEL_NAME}/resolve/") })
        assertTrue(c.all.all { it.url.substringAfterLast('/') == it.relativePath.substringAfterLast('/') })
        assertTrue(c.all.all { it.sha256.matches(Regex("[0-9a-f]{64}")) })
        assertTrue(c.encoder.url.endsWith(".int8.onnx"))
        assertTrue(c.joiner.url.endsWith(".int8.onnx"))
        assertTrue(c.all.all { it.relativePath.startsWith("kws-gigaspeech-3.3M/") })
        assertEquals(6_038_734L, c.totalBytes)
        // Não colide com os arquivos do STT no mesmo filesDir/models.
        val stt = SttModelCatalog.DEFAULT.all.map { it.relativePath }.toSet()
        assertTrue(c.all.none { it.relativePath in stt })
    }

    @Test
    fun `tokens do catalogo batem com a copia de teste`() {
        val bytes = javaClass.getResource("/kws/tokens.txt")!!.readBytes()
        assertEquals(KwsModelCatalog.DEFAULT.tokens.sizeBytes, bytes.size.toLong())
        assertEquals(KwsModelCatalog.DEFAULT.tokens.sha256, sha256(bytes))
    }

    private fun sha256(bytes: ByteArray): String =
        MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }
}
