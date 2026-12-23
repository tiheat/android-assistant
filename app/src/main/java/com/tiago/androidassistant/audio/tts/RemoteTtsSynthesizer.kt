package com.tiago.androidassistant.audio.tts

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.filterIsInstance
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.merge
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import java.util.concurrent.atomic.AtomicLong

/**
 * [SpeechSynthesizer] que fala com um TTS remoto OpenAI-compatible (LiteLLM
 * `/v1/audio/speech`) e cai para o [fallback] on-device sempre que o remoto não está
 * configurado ([config] devolve `null`), falha, demora demais ou está sem rede.
 *
 * - Configuração: [config] é lida a cada trecho, já dentro da fila (pode suspender, ex.: à
 *   espera da primeira leitura do DataStore logo após abrir o app), sem perder a ordem.
 *
 * - Ordem: as frases tocam na ordem do [speak], mesmo vindo de motores diferentes.
 * - Latência: cada [speak] já dispara o pedido HTTP; enquanto uma frase toca, as
 *   seguintes são baixadas (até [maxParallelFetches] pedidos ao mesmo tempo).
 * - Interrupção: [stop] cancela os pedidos, corta o AudioTrack e para o [fallback].
 * - Depois de uma falha do remoto, as frases seguintes vão direto para o [fallback]
 *   por [fallbackCooldownMs], para não esperar um timeout por frase.
 * - Falha do remoto com fallback bem-sucedido não vira [TtsEvent.Error] (a fala saiu);
 *   só os erros do [fallback] são repassados.
 */
class RemoteTtsSynthesizer(
    private val fallback: SpeechSynthesizer,
    private val client: RemoteSpeechClient,
    private val player: PcmPlayer,
    private val config: suspend () -> RemoteTtsConfig?,
    private val scope: CoroutineScope,
    private val maxParallelFetches: Int = 2,
    private val fallbackCooldownMs: Long = 60_000L,
    private val clock: () -> Long = { System.nanoTime() / 1_000_000L },
    private val log: (String, Throwable?) -> Unit = { _, _ -> },
) : SpeechSynthesizer {

    private sealed interface Audio {
        class Pcm(val bytes: ByteArray) : Audio
        data object Fallback : Audio
    }

    private class Item(val id: String, val text: String, val audio: Deferred<Audio>)

    private inner class Session {
        val job: Job = SupervisorJob(this@RemoteTtsSynthesizer.scope.coroutineContext[Job])
        val scope: CoroutineScope = CoroutineScope(this@RemoteTtsSynthesizer.scope.coroutineContext + job)
        val queue = Channel<Item>(Channel.UNLIMITED)
    }

    private val lock = Any()
    private var session: Session? = null
    private var pending = 0
    private var released = false
    private val ids = AtomicLong(0)
    private val fetchPermits = Semaphore(maxParallelFetches.coerceAtLeast(1))

    @Volatile
    private var degradedUntil = Long.MIN_VALUE

    private val _events = MutableSharedFlow<TtsEvent>(extraBufferCapacity = EVENT_BUFFER)
    override val events: Flow<TtsEvent> = merge(_events, fallback.events.filterIsInstance<TtsEvent.Error>())

    override val isReady: StateFlow<Boolean> = fallback.isReady

    private val _isSpeaking = MutableStateFlow(false)
    override val isSpeaking: StateFlow<Boolean> = _isSpeaking.asStateFlow()

    override fun speak(text: String) {
        val speakable = SpeechTextSanitizer.sanitize(text)
        if (speakable.isEmpty()) return
        synchronized(lock) {
            if (released) return
            val s = session ?: Session().also {
                session = it
                it.scope.launch { playLoop(it) }
            }
            // A ordem vem da fila; a decisão de motor (e a leitura da config) acontece no async.
            val audio: Deferred<Audio> = s.scope.async { resolve(speakable) }
            pending++
            _isSpeaking.value = true
            s.queue.trySend(Item("remote-tts-${ids.incrementAndGet()}", speakable, audio))
        }
    }

    private suspend fun resolve(text: String): Audio {
        if (clock() < degradedUntil) return Audio.Fallback
        val remote = try {
            config()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            log("Falha ao ler a configuração da voz; usando a voz do aparelho", e)
            null
        } ?: return Audio.Fallback
        return fetch(remote, text)
    }

    private suspend fun fetch(remote: RemoteTtsConfig, text: String): Audio = try {
        if (clock() < degradedUntil) {
            Audio.Fallback
        } else {
            fetchPermits.withPermit { Audio.Pcm(client.synthesize(remote, text)) }
        }
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        degrade("TTS remoto falhou; usando a voz do aparelho", e)
        Audio.Fallback
    }

    private fun degrade(message: String, e: Throwable) {
        degradedUntil = clock() + fallbackCooldownMs
        log(message, e)
    }

    private suspend fun playLoop(s: Session) {
        try {
            for (item in s.queue) {
                when (val audio = item.audio.await()) {
                    is Audio.Pcm -> {
                        // Fala do aparelho ainda tocando (frase anterior em fallback): espera acabar.
                        fallback.isSpeaking.first { !it }
                        if (!isActive(s)) return
                        _events.tryEmit(TtsEvent.UtteranceStarted(item.id))
                        try {
                            player.play(audio.bytes)
                            _events.tryEmit(TtsEvent.UtteranceCompleted(item.id))
                        } catch (e: CancellationException) {
                            throw e
                        } catch (e: Exception) {
                            degrade("Falha ao tocar o áudio remoto; usando a voz do aparelho", e)
                            player.stop()
                            if (!dispatchToFallback(s, item.text)) return
                        }
                    }
                    Audio.Fallback -> if (!dispatchToFallback(s, item.text)) return
                }
                if (finishItem(s)) {
                    // Fila vazia: espera o fallback terminar antes de dizer que acabou.
                    player.stop()
                    fallback.isSpeaking.first { !it }
                    val completed = synchronized(lock) {
                        if (session !== s || pending > 0) {
                            false
                        } else {
                            _isSpeaking.value = false
                            true
                        }
                    }
                    if (completed) _events.tryEmit(TtsEvent.Completed)
                }
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            log("Fila do TTS remoto falhou", e)
            _events.tryEmit(TtsEvent.Error("Falha na fala", cause = e))
            stop()
        }
    }

    private fun isActive(s: Session): Boolean = synchronized(lock) { session === s && !released }

    /** Entrega a frase ao TTS do aparelho (enfileira, não espera). `false` se a sessão parou. */
    private fun dispatchToFallback(s: Session, text: String): Boolean = synchronized(lock) {
        if (session !== s || released) return false
        fallback.speak(text)
        true
    }

    /** `true` quando a fila ficou vazia. */
    private fun finishItem(s: Session): Boolean = synchronized(lock) {
        if (session !== s) return false
        pending = (pending - 1).coerceAtLeast(0)
        pending == 0
    }

    override fun stop() {
        val s = synchronized(lock) {
            pending = 0
            _isSpeaking.value = false
            session.also { session = null }
        }
        s?.queue?.close()
        s?.job?.cancel()
        player.stop()
        fallback.stop()
    }

    override fun release() {
        synchronized(lock) {
            if (released) return
            released = true
        }
        stop()
        player.release()
        fallback.release()
    }

    /** Volta a tentar o remoto na próxima frase (ex.: depois de mudar as configurações). */
    fun resetFallbackCooldown() {
        degradedUntil = Long.MIN_VALUE
    }

    private companion object {
        const val EVENT_BUFFER = 64
    }
}
