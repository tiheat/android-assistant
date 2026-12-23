package com.tiago.androidassistant.audio.stt

import com.tiago.androidassistant.llm.LlmException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * STT no servidor (LiteLLM, `/v1/audio/transcriptions`): o comando vira um WAV PCM16 mono
 * na taxa recebida e vai para [client]. O áudio sai do aparelho; por isso é opt-in nas
 * Configurações. Nada nativo a liberar.
 */
class RemoteSpeechRecognizer(
    private val client: TranscriptionClient,
    private val config: TranscriptionConfig,
) : SpeechRecognizer {

    override suspend fun transcribe(samples: FloatArray, sampleRate: Int): String {
        if (samples.isEmpty()) return ""
        val wav = withContext(Dispatchers.Default) { encodeWav16(samples, sampleRate) }
        return cleanWhisperText(client.transcribe(config, wav))
    }

    override fun close() = Unit
}

/** Pausa padrão do remoto depois de rede/timeout/gateway fora (igual à do TTS via LiteLLM). */
const val REMOTE_STT_COOLDOWN_MS: Long = 60_000

/**
 * Pausa do STT remoto depois de um erro de rede, timeout ou gateway fora do ar: enquanto ativa,
 * os comandos vão direto ao Whisper do aparelho, sem esperar o servidor de novo. Compartilhada
 * entre as interações (o [FallbackSpeechRecognizer] é criado a cada comando). Thread-safe.
 */
class RemoteSttCooldown(
    private val durationMs: Long = REMOTE_STT_COOLDOWN_MS,
    private val nowMs: () -> Long = { System.nanoTime() / 1_000_000 },
) {
    @Volatile
    private var until: Long? = null

    val isActive: Boolean
        get() = until?.let { nowMs() < it } == true

    /** Abre a pausa a partir de agora. */
    fun trip() {
        until = nowMs() + durationMs
    }

    /** O servidor respondeu: sem pausa. */
    fun reset() {
        until = null
    }

    companion object {
        /** Falhas que indicam servidor/rede fora (não erro de configuração, como 401/400). */
        fun isOutage(error: Throwable): Boolean = when (error) {
            is LlmException.Network, is LlmException.Timeout -> true
            is LlmException.Http -> error.status == 502 || error.status == 503 || error.status == 504
            else -> false
        }
    }
}

/**
 * Transcreve com [primary] (remoto) e, se ele falhar (rede, timeout, HTTP, modelo sem
 * áudio…), com o reconhecedor do aparelho criado por [fallback] só nessa hora — o Whisper
 * local (~100 MB nativos) não fica carregado à toa quando o servidor responde.
 *
 * Rede/timeout/gateway fora abrem a [cooldown]: enquanto ela vale, o remoto nem é tentado.
 * [preloaded] é o Whisper já carregado pelo chamador (ex.: a pausa já estava ativa).
 *
 * Texto vazio do servidor é resposta válida ("sem fala"), não falha. Cancelamento não cai
 * na reserva. Depois de uma reserva, [notice] traz um aviso curto (o detalhe vai só ao log).
 */
class FallbackSpeechRecognizer(
    private val primary: SpeechRecognizer,
    private val fallback: suspend () -> SpeechRecognizer,
    private val cooldown: RemoteSttCooldown = RemoteSttCooldown(),
    private val log: (String, Throwable?) -> Unit = { _, _ -> },
    preloaded: SpeechRecognizer? = null,
) : SpeechRecognizer {

    @Volatile
    override var notice: String? = null
        private set

    @Volatile
    private var backup: SpeechRecognizer? = preloaded

    @Volatile
    private var closed = false

    override suspend fun transcribe(samples: FloatArray, sampleRate: Int): String {
        notice = null
        if (cooldown.isActive) {
            log("Transcrição remota em pausa após falha do servidor; usando a do aparelho", null)
        } else {
            val failure = try {
                return primary.transcribe(samples, sampleRate).also { cooldown.reset() }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                e
            }
            if (RemoteSttCooldown.isOutage(failure)) cooldown.trip()
            log("Transcrição remota falhou; usando a do aparelho", failure)
        }
        val local = backup ?: fallback().also { created ->
            backup = created
            if (closed) created.close()
        }
        val text = local.transcribe(samples, sampleRate)
        notice = FALLBACK_NOTICE
        return text
    }

    override fun close() {
        closed = true
        runCatching { primary.close() }
        backup?.let { runCatching { it.close() } }
    }

    companion object {
        /** Aviso da tela: curto, sem host, IP ou mensagem técnica (o detalhe fica no log). */
        const val FALLBACK_NOTICE: String = "Servidor de transcrição indisponível; usei a do aparelho."
    }
}
