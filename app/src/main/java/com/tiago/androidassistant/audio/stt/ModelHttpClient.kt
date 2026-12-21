package com.tiago.androidassistant.audio.stt

import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.Closeable
import java.io.IOException
import java.io.InputStream
import java.util.concurrent.TimeUnit

/** Corpo de uma resposta HTTP bem-sucedida; fechar libera a conexão. */
class DownloadBody(
    val stream: InputStream,
    /** `-1` quando o servidor não informa. */
    val contentLength: Long,
    private val onClose: () -> Unit = { stream.close() },
) : Closeable {
    override fun close() = onClose()
}

/** Abstração mínima de HTTP GET para baixar modelos (permite fake nos testes). */
fun interface ModelHttpClient {
    /** Abre um GET em [url]; lança [IOException] se a resposta não for 2xx. Bloqueante. */
    @Throws(IOException::class)
    fun open(url: String): DownloadBody
}

class OkHttpModelHttpClient(
    private val client: OkHttpClient = defaultClient(),
) : ModelHttpClient {

    override fun open(url: String): DownloadBody {
        val response = client.newCall(Request.Builder().url(url).get().build()).execute()
        if (!response.isSuccessful) {
            val code = response.code
            response.close()
            throw IOException("HTTP $code ao baixar $url")
        }
        val body = response.body ?: run {
            response.close()
            throw IOException("Resposta sem corpo: $url")
        }
        return DownloadBody(body.byteStream(), body.contentLength()) { response.close() }
    }

    companion object {
        // HF e GitHub respondem 302 para CDN; OkHttp segue redirects por padrão.
        fun defaultClient(): OkHttpClient = OkHttpClient.Builder()
            .connectTimeout(30, TimeUnit.SECONDS)
            .readTimeout(60, TimeUnit.SECONDS)
            .build()
    }
}
