package com.tiago.androidassistant.audio.tts

import android.content.Context
import androidx.annotation.StringRes
import com.tiago.androidassistant.R

/** Mensagem de erro do TTS remoto para a UI: recurso de string + argumentos de formatação. */
data class RemoteTtsUserMessage(@StringRes val resId: Int, val args: List<Any> = emptyList()) {
    fun resolve(context: Context): String = context.getString(resId, *args.toTypedArray())
}

/**
 * Mensagem em pt-BR (strings.xml) para uma falha do TTS remoto. Nunca usa o corpo cru da
 * resposta (pode ser JSON em inglês do provedor). Mensagens de [RemoteTtsException.Protocol] são
 * do próprio app, já em pt-BR, e passam como argumento.
 */
fun remoteTtsUserMessage(error: Throwable): RemoteTtsUserMessage = when (error) {
    is RemoteTtsException.Http -> when (error.code) {
        400, 422 -> RemoteTtsUserMessage(R.string.tts_error_http_bad_request, listOf(error.code))
        401, 403 -> RemoteTtsUserMessage(R.string.tts_error_http_auth, listOf(error.code))
        404 -> RemoteTtsUserMessage(R.string.tts_error_http_not_found)
        408, 504 -> RemoteTtsUserMessage(R.string.tts_error_http_slow, listOf(error.code))
        429 -> RemoteTtsUserMessage(R.string.tts_error_http_rate_limit)
        in 500..599 -> RemoteTtsUserMessage(R.string.tts_error_http_server, listOf(error.code))
        else -> RemoteTtsUserMessage(R.string.tts_error_http_other, listOf(error.code))
    }
    is RemoteTtsException.Network -> RemoteTtsUserMessage(R.string.tts_error_network)
    is RemoteTtsException.Timeout -> RemoteTtsUserMessage(R.string.tts_error_timeout)
    is RemoteTtsException.Protocol -> error.message
        ?.let { RemoteTtsUserMessage(R.string.tts_error_protocol, listOf(it)) }
        ?: RemoteTtsUserMessage(R.string.tts_error_protocol_generic)
    else -> RemoteTtsUserMessage(R.string.tts_error_playback)
}

/**
 * Linha de log de uma falha do TTS remoto: só `HTTP <status>` (na mensagem da exceção); o trecho
 * do corpo da resposta entra apenas quando [includeBody] (build debug).
 */
fun remoteTtsLogMessage(message: String, error: Throwable?, includeBody: Boolean): String {
    val body = (error as? RemoteTtsException.Http)?.body?.takeIf { includeBody && it.isNotBlank() }
    return if (body == null) message else "$message (corpo: $body)"
}
