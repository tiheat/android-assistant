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
 * - **Voz fixa no turno** (issue #79): entre [beginTurn] e [endTurn], assim que um trecho do turno
 *   cai no aparelho (motor "No aparelho", cooldown, falha do remoto ou do AudioTrack), os trechos
 *   ainda não tocados do turno também vão para o aparelho — mesmo os que o remoto já entregou e
 *   mesmo que o cooldown acabe no meio do turno. Assim o turno nunca volta da voz do aparelho
 *   para a remota; a única troca possível é remota → aparelho, quando o remoto falha depois de
 *   já ter tocado algum trecho (a fala não se perde). Fora de um turno vale a escolha por trecho.
 *   O resumo do turno vai para o [log] sem o texto falado.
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
        class Fallback(val reason: FallbackReason) : Audio
    }

    /** Por que um trecho foi para a voz do aparelho (só para o log do turno; sem o texto). */
    internal enum class FallbackReason(val label: String) {
        NOT_CONFIGURED("motor do aparelho/configuração"),
        COOLDOWN("remoto em pausa depois de falha"),
        REMOTE_FAILED("falha do TTS remoto"),
        PLAYER_FAILED("falha ao tocar o áudio remoto"),
        TURN_LOCKED("turno já na voz do aparelho"),
    }

    private enum class TurnVoice { REMOTE, DEVICE }

    /** Estado do turno aberto por [beginTurn] (só com [lock]). */
    private class Turn {
        var voice: TurnVoice? = null
        var reason: FallbackReason? = null
        var switched = false
        var remoteSegments = 0
        var deviceSegments = 0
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

    private var turn: Turn? = null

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
        val audio = resolveEngine(text)
        // Um trecho do turno no aparelho: o resto do turno também vai para o aparelho (sem pedir o
        // remoto à toa e sem voltar à voz remota se o cooldown acabar no meio do turno).
        if (audio is Audio.Fallback) synchronized(lock) { turn?.let { lockToDevice(it, audio.reason) } }
        return audio
    }

    private suspend fun resolveEngine(text: String): Audio {
        if (turnOnDevice()) return Audio.Fallback(FallbackReason.TURN_LOCKED)
        if (clock() < degradedUntil) return Audio.Fallback(FallbackReason.COOLDOWN)
        val remote = try {
            config()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            log("Falha ao ler a configuração da voz; usando a voz do aparelho", e)
            null
        } ?: return Audio.Fallback(FallbackReason.NOT_CONFIGURED)
        return fetch(remote, text)
    }

    private suspend fun fetch(remote: RemoteTtsConfig, text: String): Audio = try {
        when {
            turnOnDevice() -> Audio.Fallback(FallbackReason.TURN_LOCKED)
            clock() < degradedUntil -> Audio.Fallback(FallbackReason.COOLDOWN)
            else -> fetchPermits.withPermit {
                if (turnOnDevice()) Audio.Fallback(FallbackReason.TURN_LOCKED) else Audio.Pcm(client.synthesize(remote, text))
            }
        }
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        degrade("TTS remoto falhou; usando a voz do aparelho", e)
        Audio.Fallback(FallbackReason.REMOTE_FAILED)
    }

    private fun turnOnDevice(): Boolean = synchronized(lock) { turn?.voice == TurnVoice.DEVICE }

    /** Só com [lock]. A primeira causa do aparelho fica para o resumo do turno. */
    private fun lockToDevice(t: Turn, reason: FallbackReason) {
        if (t.voice == TurnVoice.DEVICE) return
        if (t.voice == TurnVoice.REMOTE) t.switched = true
        t.voice = TurnVoice.DEVICE
        t.reason = reason
    }

    /**
     * Motor de um trecho na hora de tocar (na ordem da fila): `true` = toca o PCM remoto. Um PCM já
     * baixado vai para o aparelho se o turno já caiu no aparelho.
     */
    private fun playRemote(): Boolean = synchronized(lock) {
        val t = turn ?: return@synchronized true
        if (t.voice == TurnVoice.DEVICE) {
            t.deviceSegments++
            false
        } else {
            t.voice = TurnVoice.REMOTE
            t.remoteSegments++
            true
        }
    }

    private fun countDevice() = synchronized(lock) { turn?.let { it.deviceSegments++ } }

    override fun beginTurn() {
        synchronized(lock) { turn = Turn() }
    }

    override fun endTurn() {
        val t = synchronized(lock) { turn.also { turn = null } } ?: return
        if (t.remoteSegments + t.deviceSegments == 0) return
        log(turnSummary(t.voice == TurnVoice.DEVICE, t.switched, t.reason, t.remoteSegments, t.deviceSegments), null)
    }

    private fun degrade(message: String, e: Throwable) {
        degradedUntil = clock() + fallbackCooldownMs
        log(message, e)
    }

    private suspend fun playLoop(s: Session) {
        try {
            for (item in s.queue) {
                when (val audio = item.audio.await()) {
                    is Audio.Pcm -> if (!playRemote()) {
                        // O turno já caiu no aparelho: o áudio remoto baixado não toca (mesma voz).
                        if (!dispatchToFallback(s, item.text)) return
                    } else {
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
                            synchronized(lock) { turn?.let { lockToDevice(it, FallbackReason.PLAYER_FAILED) } }
                            player.stop()
                            if (!dispatchToFallback(s, item.text)) return
                        }
                    }
                    is Audio.Fallback -> {
                        countDevice()
                        if (!dispatchToFallback(s, item.text)) return
                    }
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

    internal companion object {
        private const val EVENT_BUFFER = 64

        /** Linha do log no fim do turno: qual voz saiu, e por quê (nunca o texto falado). */
        internal fun turnSummary(device: Boolean, switched: Boolean, reason: FallbackReason?, remote: Int, onDevice: Int): String {
            val why = reason?.label ?: "desconhecido"
            return when {
                switched -> "Voz do turno: remota → aparelho ($why); $remote trecho(s) remoto(s), $onDevice no aparelho"
                device -> "Voz do turno: aparelho ($why); $onDevice trecho(s)"
                else -> "Voz do turno: remota; $remote trecho(s)"
            }
        }
    }
}
