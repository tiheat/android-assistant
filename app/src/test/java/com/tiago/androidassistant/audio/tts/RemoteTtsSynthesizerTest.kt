package com.tiago.androidassistant.audio.tts

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class RemoteTtsSynthesizerTest {

    private class FakeFallback : SpeechSynthesizer {
        val spoken = mutableListOf<String>()
        var stops = 0
        val errors = MutableSharedFlow<TtsEvent>(extraBufferCapacity = 8)
        override val events: Flow<TtsEvent> = errors
        override val isReady = MutableStateFlow(true)
        override val isSpeaking = MutableStateFlow(false)
        override fun speak(text: String) {
            spoken += text
            isSpeaking.value = true
        }
        fun finish() {
            isSpeaking.value = false
        }
        override fun stop() {
            stops++
            isSpeaking.value = false
        }
        override fun release() = Unit
    }

    private class FakeClient : RemoteSpeechClient {
        val requests = mutableListOf<String>()
        val cancelled = mutableListOf<String>()
        val replies = mutableMapOf<String, CompletableDeferred<ByteArray>>()
        var inFlight = 0
        var maxInFlight = 0
        fun reply(text: String) = replies.getOrPut(text) { CompletableDeferred() }
        override suspend fun synthesize(config: RemoteTtsConfig, text: String): ByteArray {
            requests += text
            inFlight++
            maxInFlight = maxOf(maxInFlight, inFlight)
            try {
                return reply(text).await()
            } catch (e: CancellationException) {
                cancelled += text
                throw e
            } finally {
                inFlight--
            }
        }
    }

    private class FakePlayer : PcmPlayer {
        val played = mutableListOf<String>()
        var stops = 0
        var failNext = false
        private var current: CompletableDeferred<Unit>? = null
        override suspend fun play(pcm: ByteArray) {
            if (failNext) {
                failNext = false
                error("AudioTrack quebrou")
            }
            played += pcm.decodeToString()
            val done = CompletableDeferred<Unit>()
            current = done
            done.await()
        }
        fun finishCurrent() {
            current?.complete(Unit)
            current = null
        }
        val isPlaying get() = current != null
        override fun stop() {
            stops++
        }
        override fun release() = Unit
    }

    private val remoteConfig = RemoteTtsConfig(baseUrl = "http://x", model = "m", voice = "marin")

    private class Rig(
        val fallback: FakeFallback,
        val client: FakeClient,
        val player: FakePlayer,
        val tts: RemoteTtsSynthesizer,
        val config: MutableStateFlow<RemoteTtsConfig?>,
        val events: MutableList<TtsEvent>,
        val logs: MutableList<String>,
    )

    private fun TestScope.rig(config: RemoteTtsConfig? = remoteConfig, cooldownMs: Long = 60_000): Rig {
        val fallback = FakeFallback()
        val client = FakeClient()
        val player = FakePlayer()
        val cfg = MutableStateFlow(config)
        val logs = mutableListOf<String>()
        val tts = RemoteTtsSynthesizer(
            fallback = fallback,
            client = client,
            player = player,
            config = { cfg.value },
            scope = backgroundScope,
            fallbackCooldownMs = cooldownMs,
            clock = { testScheduler.currentTime },
            log = { message, _ -> logs += message },
        )
        val events = mutableListOf<TtsEvent>()
        backgroundScope.launch { tts.events.collect { events += it } }
        runCurrent()
        return Rig(fallback, client, player, tts, cfg, events, logs)
    }

    private fun audio(text: String) = text.toByteArray()

    @Test
    fun `not configured speaks everything on device, in order, without waiting`() = runTest {
        val r = rig(config = null)
        r.tts.speak("Primeira.")
        r.tts.speak("Segunda.")
        assertTrue(r.tts.isSpeaking.value)
        runCurrent()

        assertEquals(listOf("Primeira.", "Segunda."), r.fallback.spoken)
        assertTrue(r.client.requests.isEmpty())
        assertTrue(r.tts.isSpeaking.value)
        r.fallback.finish()
        runCurrent()
        assertFalse(r.tts.isSpeaking.value)
        assertTrue(r.events.contains(TtsEvent.Completed))
    }

    @Test
    fun `plays remote sentences in order even when later ones arrive first`() = runTest {
        val r = rig()
        r.tts.speak("Um.")
        r.tts.speak("Dois.")
        r.tts.speak("Três.")
        runCurrent()

        r.client.reply("Dois.").complete(audio("Dois."))
        r.client.reply("Três.").complete(audio("Três."))
        runCurrent()
        assertTrue("não pode tocar fora de ordem", r.player.played.isEmpty())

        r.client.reply("Um.").complete(audio("Um."))
        runCurrent()
        assertEquals(listOf("Um."), r.player.played)
        r.player.finishCurrent(); runCurrent()
        r.player.finishCurrent(); runCurrent()
        assertTrue(r.tts.isSpeaking.value)
        r.player.finishCurrent(); runCurrent()

        assertEquals(listOf("Um.", "Dois.", "Três."), r.player.played)
        assertTrue(r.fallback.spoken.isEmpty())
        assertFalse(r.tts.isSpeaking.value)
        assertEquals(TtsEvent.Completed, r.events.last())
        assertFalse(r.events.any { it is TtsEvent.Error })
    }

    @Test
    fun `prefetches next sentence while current one plays, with bounded parallelism`() = runTest {
        val r = rig()
        listOf("A.", "B.", "C.", "D.").forEach(r.tts::speak)
        runCurrent()
        assertEquals("no máximo 2 pedidos ao mesmo tempo", 2, r.client.maxInFlight)
        assertEquals(listOf("A.", "B."), r.client.requests)

        r.client.reply("A.").complete(audio("A."))
        runCurrent()
        assertTrue(r.player.isPlaying)
        assertTrue("C. é pedido enquanto A. toca", "C." in r.client.requests)
    }

    @Test
    fun `remote failure falls back for that sentence and skips remote during cooldown`() = runTest {
        val r = rig()
        r.tts.speak("Um.")
        r.tts.speak("Dois.")
        runCurrent()
        r.client.reply("Um.").complete(audio("Um."))
        r.client.reply("Dois.").completeExceptionally(RemoteTtsException.Timeout())
        runCurrent()
        assertEquals(listOf("Um."), r.player.played)
        assertTrue("fallback espera a frase remota acabar", r.fallback.spoken.isEmpty())

        r.player.finishCurrent(); runCurrent()
        assertEquals(listOf("Dois."), r.fallback.spoken)

        r.tts.speak("Três.")
        runCurrent()
        assertEquals("dentro do cooldown não tenta o remoto", listOf("Um.", "Dois."), r.client.requests)
        r.fallback.finish(); runCurrent()
        assertEquals(listOf("Dois.", "Três."), r.fallback.spoken)
        assertTrue(r.tts.isSpeaking.value)
        r.fallback.finish(); runCurrent()
        assertFalse(r.tts.isSpeaking.value)
        assertFalse("fallback deu certo: sem aviso de erro", r.events.any { it is TtsEvent.Error })
    }

    @Test
    fun `remote is tried again after cooldown or reset`() = runTest {
        val r = rig(cooldownMs = 1_000)
        r.tts.speak("Um.")
        runCurrent()
        r.client.reply("Um.").completeExceptionally(RemoteTtsException.Network(RuntimeException("offline")))
        runCurrent()
        r.fallback.finish(); runCurrent()

        testScheduler.advanceTimeBy(1_001)
        r.tts.speak("Dois.")
        runCurrent()
        assertEquals(listOf("Um.", "Dois."), r.client.requests)

        r.client.reply("Dois.").completeExceptionally(RemoteTtsException.Http(500, ""))
        runCurrent()
        r.fallback.finish(); runCurrent()
        r.tts.resetFallbackCooldown()
        r.tts.speak("Três.")
        runCurrent()
        assertEquals(listOf("Um.", "Dois.", "Três."), r.client.requests)
    }

    @Test
    fun `wait for device speech before playing a later remote sentence`() = runTest {
        val r = rig()
        r.tts.speak("Um.")
        r.tts.speak("Dois.")
        runCurrent()
        r.client.reply("Um.").completeExceptionally(RemoteTtsException.Timeout())
        runCurrent()
        // Volta a usar o remoto para a frase seguinte (já pedida antes da falha).
        r.client.reply("Dois.").complete(audio("Dois."))
        runCurrent()
        assertEquals(listOf("Um."), r.fallback.spoken)
        assertTrue("não toca por cima do fallback", r.player.played.isEmpty())
        r.fallback.finish(); runCurrent()
        assertEquals(listOf("Dois."), r.player.played)
    }

    @Test
    fun `player failure falls back to device voice`() = runTest {
        val r = rig()
        r.player.failNext = true
        r.tts.speak("Um.")
        runCurrent()
        r.client.reply("Um.").complete(audio("Um."))
        runCurrent()
        assertEquals(listOf("Um."), r.fallback.spoken)
        r.fallback.finish(); runCurrent()
        assertFalse(r.tts.isSpeaking.value)
    }

    @Test
    fun `stop cancels pending requests, cuts audio and stops device voice`() = runTest {
        val r = rig()
        r.tts.speak("Um.")
        r.tts.speak("Dois.")
        r.tts.speak("Três.")
        runCurrent()
        r.client.reply("Um.").complete(audio("Um."))
        runCurrent()
        assertTrue(r.player.isPlaying)

        r.tts.stop()
        assertFalse("isSpeaking cai na hora", r.tts.isSpeaking.value)
        runCurrent()
        assertTrue(r.player.stops >= 1)
        assertTrue(r.fallback.stops >= 1)
        assertTrue("Dois." in r.client.cancelled)

        r.client.reply("Três.").complete(audio("Três."))
        r.player.finishCurrent()
        runCurrent()
        assertEquals(listOf("Um."), r.player.played)
        assertFalse(r.events.contains(TtsEvent.Completed))

        // Depois do stop, uma nova fala funciona normalmente.
        r.tts.speak("Quatro.")
        runCurrent()
        r.client.reply("Quatro.").complete(audio("Quatro."))
        runCurrent()
        assertEquals(listOf("Um.", "Quatro."), r.player.played)
    }

    @Test
    fun `sanitizes text before sending and ignores unspeakable chunks`() = runTest {
        val r = rig()
        r.tts.speak("**Olá** 😀 [link](https://x.y)")
        r.tts.speak("🎉🎉")
        runCurrent()
        assertEquals(1, r.client.requests.size)
        assertFalse(r.client.requests[0].contains("*"))
        assertFalse(r.client.requests[0].contains("😀"))
        assertTrue(r.client.requests[0].contains("Olá"))
    }

    @Test
    fun `switching engine applies to next sentence`() = runTest {
        val r = rig(config = null)
        r.tts.speak("Um.")
        runCurrent()
        r.fallback.finish(); runCurrent()
        r.config.value = remoteConfig
        r.tts.speak("Dois.")
        runCurrent()
        assertEquals(listOf("Dois."), r.client.requests)
    }

    @Test
    fun `forwards device voice errors only`() = runTest {
        val r = rig(config = null)
        r.fallback.errors.tryEmit(TtsEvent.Error("TTS indisponível"))
        r.fallback.errors.tryEmit(TtsEvent.Completed)
        runCurrent()
        assertEquals(listOf<TtsEvent>(TtsEvent.Error("TTS indisponível")), r.events)
    }

    @Test
    fun `streaming tts completes after remote sentences finish`() = runTest {
        val r = rig()
        val streaming = StreamingTts(r.tts, backgroundScope)
        val job = streaming.speak(flowOf("Oi, tudo bem? ", "Eu sou o Lume."))
        runCurrent()
        assertEquals(listOf("Oi, tudo bem?", "Eu sou o Lume."), r.client.requests)
        r.client.replies.values.forEach { it.complete("x".toByteArray()) }
        runCurrent()
        assertFalse(job.isCompleted)
        r.player.finishCurrent(); runCurrent()
        r.player.finishCurrent(); runCurrent()
        assertTrue(job.isCompleted)
        assertEquals(StreamingTtsState.Completed, streaming.state.value)
    }

    @Test
    fun `streaming stop interrupts remote speech`() = runTest {
        val r = rig()
        val streaming = StreamingTts(r.tts, backgroundScope)
        streaming.speak(flowOf("Um. ", "Dois."))
        runCurrent()
        r.client.reply("Um.").complete(audio("Um."))
        runCurrent()
        streaming.stop()
        runCurrent()
        assertEquals(StreamingTtsState.Stopped, streaming.state.value)
        assertTrue("Dois." in r.client.cancelled)
        assertFalse(r.tts.isSpeaking.value)
    }

    @Test
    fun `first sentence waits for the stored config instead of assuming the device voice`() = runTest {
        val fallback = FakeFallback()
        val client = FakeClient()
        val player = FakePlayer()
        val gate = CompletableDeferred<RemoteTtsConfig?>()
        val tts = RemoteTtsSynthesizer(
            fallback = fallback,
            client = client,
            player = player,
            config = { gate.await() },
            scope = backgroundScope,
            clock = { testScheduler.currentTime },
        )
        tts.speak("Primeira.")
        tts.speak("Segunda.")
        runCurrent()
        assertTrue(tts.isSpeaking.value)
        assertTrue("ainda sem config: nada vai para o aparelho", fallback.spoken.isEmpty())
        assertTrue(client.requests.isEmpty())

        gate.complete(remoteConfig)
        runCurrent()
        assertEquals(listOf("Primeira.", "Segunda."), client.requests)
        assertTrue(fallback.spoken.isEmpty())
    }

    @Test
    fun `config read failure falls back to the device voice`() = runTest {
        val fallback = FakeFallback()
        val tts = RemoteTtsSynthesizer(
            fallback = fallback,
            client = FakeClient(),
            player = FakePlayer(),
            config = { error("DataStore quebrado") },
            scope = backgroundScope,
            clock = { testScheduler.currentTime },
        )
        tts.speak("Oi.")
        runCurrent()
        assertEquals(listOf("Oi."), fallback.spoken)
    }

    // ------------------------------------------------------------ voz fixa no turno (issue #79)

    /** Falha anterior deixa o remoto em cooldown (como um turno que falhou logo antes). */
    private fun TestScope.degrade(r: Rig) {
        r.tts.speak("Antes.")
        runCurrent()
        r.client.reply("Antes.").completeExceptionally(RemoteTtsException.Timeout())
        runCurrent()
        r.fallback.finish(); runCurrent()
    }

    @Test
    fun `sem turno - cooldown que acaba entre a frase de espera e a resposta mistura as vozes (causa da issue 79)`() = runTest {
        val r = rig(cooldownMs = 1_000)
        degrade(r)
        r.tts.speak("Um momento, vou verificar.")
        runCurrent()
        r.fallback.finish(); runCurrent()
        testScheduler.advanceTimeBy(1_001) // a ferramenta roda e o cooldown acaba
        r.tts.speak("São dez horas.")
        runCurrent()
        assertEquals("espera no aparelho", listOf("Antes.", "Um momento, vou verificar."), r.fallback.spoken)
        assertEquals("resposta pedida ao remoto: outra voz", listOf("Antes.", "São dez horas."), r.client.requests)
    }

    @Test
    fun `turno - cooldown que acaba no meio do turno nao volta para a voz remota`() = runTest {
        val r = rig(cooldownMs = 1_000)
        degrade(r)
        r.tts.beginTurn()
        r.tts.speak("Um momento, vou verificar.")
        runCurrent()
        r.fallback.finish(); runCurrent()
        testScheduler.advanceTimeBy(1_001)
        r.tts.speak("São dez horas.")
        runCurrent()
        assertEquals(listOf("Antes.", "Um momento, vou verificar.", "São dez horas."), r.fallback.spoken)
        assertEquals("nem pede o remoto no resto do turno", listOf("Antes."), r.client.requests)
        r.fallback.finish(); runCurrent()
        r.tts.endTurn()
        assertEquals("Voz do turno: aparelho (remoto em pausa depois de falha); 2 trecho(s)", r.logs.last())

        // Turno seguinte, com o cooldown vencido: volta a tentar o remoto.
        r.tts.beginTurn()
        r.tts.speak("Algo mais?")
        runCurrent()
        assertEquals(listOf("Antes.", "Algo mais?"), r.client.requests)
    }

    @Test
    fun `turno - falha do remoto com o proximo trecho ja baixado manda o resto do turno para o aparelho`() = runTest {
        val r = rig()
        r.tts.beginTurn()
        r.tts.speak("Um.")
        r.tts.speak("Dois.")
        runCurrent()
        r.client.reply("Um.").completeExceptionally(RemoteTtsException.Timeout())
        r.client.reply("Dois.").complete(audio("Dois."))
        runCurrent()
        r.fallback.finish(); runCurrent()
        assertEquals("o áudio remoto já baixado não toca", emptyList<String>(), r.player.played)
        assertEquals(listOf("Um.", "Dois."), r.fallback.spoken)
        r.fallback.finish(); runCurrent()
        assertFalse(r.tts.isSpeaking.value)
        assertFalse(r.events.any { it is TtsEvent.Error })
    }

    @Test
    fun `turno - remoto que falha depois de tocar troca uma vez so e loga a troca sem o texto`() = runTest {
        val r = rig(cooldownMs = 1_000)
        r.tts.beginTurn()
        r.tts.speak("Vou ver.")
        runCurrent()
        r.client.reply("Vou ver.").complete(audio("Vou ver."))
        runCurrent()
        r.player.finishCurrent(); runCurrent()
        r.tts.speak("Achei a luz.")
        runCurrent()
        r.client.reply("Achei a luz.").completeExceptionally(RemoteTtsException.Network(RuntimeException("offline")))
        runCurrent()
        r.fallback.finish(); runCurrent()
        testScheduler.advanceTimeBy(1_001)
        r.tts.speak("Algo mais?")
        runCurrent()
        assertEquals(listOf("Vou ver."), r.player.played)
        assertEquals("nunca volta para a remota no mesmo turno", listOf("Achei a luz.", "Algo mais?"), r.fallback.spoken)
        assertEquals(listOf("Vou ver.", "Achei a luz."), r.client.requests)
        r.fallback.finish(); runCurrent()
        r.tts.endTurn()
        val summary = r.logs.last()
        assertEquals("Voz do turno: remota → aparelho (falha do TTS remoto); 1 trecho(s) remoto(s), 2 no aparelho", summary)
        assertFalse(summary.contains("luz"))
    }

    @Test
    fun `turno - tudo remoto continua remoto e stop no meio nao encerra o turno`() = runTest {
        val r = rig()
        r.tts.beginTurn()
        r.tts.speak("Posso abrir?")
        runCurrent()
        r.client.reply("Posso abrir?").complete(audio("Posso abrir?"))
        runCurrent()
        r.player.finishCurrent(); runCurrent()
        r.tts.stop() // o StreamingTts para entre os trechos do turno (confirmação)
        r.tts.speak("Pronto.")
        runCurrent()
        r.client.reply("Pronto.").complete(audio("Pronto."))
        runCurrent()
        r.player.finishCurrent(); runCurrent()
        assertEquals(listOf("Posso abrir?", "Pronto."), r.player.played)
        assertTrue(r.fallback.spoken.isEmpty())
        r.tts.endTurn()
        assertEquals("Voz do turno: remota; 2 trecho(s)", r.logs.last())
    }

    @Test
    fun `turno - motor do aparelho nas configuracoes fala o turno todo no aparelho`() = runTest {
        val r = rig(config = null)
        r.tts.beginTurn()
        r.tts.speak("Um momento, vou verificar.")
        runCurrent()
        r.config.value = remoteConfig // mudou no meio do turno: vale no próximo
        r.tts.speak("São dez horas.")
        runCurrent()
        r.fallback.finish(); runCurrent()
        assertTrue(r.client.requests.isEmpty())
        assertEquals(listOf("Um momento, vou verificar.", "São dez horas."), r.fallback.spoken)
    }
}
