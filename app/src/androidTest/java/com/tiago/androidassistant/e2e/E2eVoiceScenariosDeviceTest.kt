package com.tiago.androidassistant.e2e

import android.os.SystemClock
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.tiago.androidassistant.audio.concat
import com.tiago.androidassistant.audio.lowNoise
import com.tiago.androidassistant.audio.readWavAsset
import com.tiago.androidassistant.audio.silence
import com.tiago.androidassistant.audio.stt.STT_SAMPLE_RATE
import com.tiago.androidassistant.core.AssistantController
import com.tiago.androidassistant.core.AssistantState
import com.tiago.androidassistant.core.MessageRole
import com.tiago.androidassistant.core.MessageStatus
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.text.Normalizer

/**
 * Cenários de voz ponta a ponta com o controlador **do app** (motores reais: "oi, lume", Silero,
 * Whisper; `OpenAiChatClient` real contra o [FakeLlmServer]); só microfone (WAV) e TTS são fakes,
 * injetados pelo hook debug-only `TestHooks`. IDs do catálogo: `docs/e2e-roteiro-device.md`.
 */
@Full
@RunWith(AndroidJUnit4::class)
class E2eVoiceScenariosDeviceTest {

    @get:Rule
    val artifacts = FailureArtifactsRule()

    private var harness: E2eHarness? = null

    private fun harness(build: () -> E2eHarness = { E2eHarness() }): E2eHarness = build().also { harness = it }

    @After
    fun tearDown() {
        harness?.close()
    }

    private fun norm(s: String) = Normalizer.normalize(s.lowercase(), Normalizer.Form.NFD).replace(Regex("\\p{M}"), "")

    private val oiLume get() = readWavAsset("wake/oi_lume_dora.wav")
    private val frase1 get() = readWavAsset("stt/frase1.wav") // "Qual vai ser a previsão do tempo amanhã em São Paulo?"
    private val frase2 get() = readWavAsset("stt/frase2.wav") // "Liga a luz da sala e coloca uma música tranquila."
    private val frase3 get() = readWavAsset("stt/frase3.wav")

    /** Tempo de parede para o microfone fake consumir [samples] (2x tempo real) + folga. */
    private fun playbackMs(samples: Int, slackMs: Long = 1_500) = samples * 1000L / STT_SAMPLE_RATE / 2 + slackMs

    private fun E2eHarness.drainMic(timeoutMs: Long = 60_000) =
        waitFor(timeoutMs, "microfone fake consumir a fila") { mic.pendingChunks == 0 }

    private fun E2eHarness.userTexts() = controller.messages.value.filter { it.role == MessageRole.USER }.map { it.text }

    private fun E2eHarness.awaitAssistantDone(count: Int, timeoutMs: Long = 120_000) = runBlocking {
        withTimeout(timeoutMs) {
            controller.messages.first { m -> m.count { it.role == MessageRole.ASSISTANT && it.status == MessageStatus.DONE } >= count }
        }
    }

    /** V-01: fluxo inteiro e métricas de latência/memória por etapa. */
    @Smoke
    @Test
    fun v01_wakeComandoSttLlmTtsVoltaAEscutar() {
        val h = harness()
        h.llm.enqueueSse("Amanhã deve fazer sol ", "em São Paulo. ", "Quer saber mais?")
        val t0 = SystemClock.elapsedRealtime()
        h.startListening()
        val ready = SystemClock.elapsedRealtime()
        E2eMetrics.check("listening_ready_ms", ready - t0, "ms", "V-01")
        E2eMetrics.check("pss_listening_kb", E2eMetrics.pssKb(), "KB", "V-01")

        h.mic.enqueue(lowNoise(1f), oiLume, lowNoise(0.4f, seed = 5), frase1, lowNoise(2f, seed = 6))
        h.awaitState(60_000) { it.isSpeakingPhase }
        h.awaitState(60_000) { it == AssistantState.Listening }

        val messages = h.controller.messages.value
        e2eLog("conversa: $messages | aviso: ${h.controller.notice.value}")
        assertEquals(listOf(MessageRole.USER, MessageRole.ASSISTANT), messages.map { it.role })
        val heard = norm(messages[0].text)
        assertTrue("transcrição inesperada: ${messages[0].text}", "tempo" in heard || "previsao" in heard)
        assertEquals("Amanhã deve fazer sol em São Paulo. Quer saber mais?", messages[1].text)
        assertEquals(MessageStatus.DONE, messages[1].status)
        assertTrue("TTS fake não falou: ${h.tts.spoken}", h.tts.spoken.joinToString(" ").contains("sol"))
        assertEquals(1, h.llm.requestCount)
        val request = h.llm.takeRequestJson()!!
        assertEquals("fake-model", request.getString("model"))
        assertTrue(request.getBoolean("stream"))
        val sent = request.getJSONArray("messages")
        assertEquals(messages[0].text, sent.getJSONObject(sent.length() - 1).getString("content"))
        assertEquals("microfone reaberto depois da fala", 2, h.mic.opens)
        val seen = h.seenStates()
        for (expected in listOf("Listening", "Capturing", "Transcribing", "Thinking")) {
            assertTrue("faltou $expected em $seen", expected in seen)
        }
        // Falando com o texto ainda chegando e/ou já completo (ADR 0031): depende do ritmo do SSE.
        assertTrue("faltou a fala em $seen", "Speaking" in seen || "SpeakingListening" in seen)

        // Latência por etapa (a partir das transições de estado).
        val capturing = h.awaitFirstAt(ready) { it is AssistantState.Capturing }
        val transcribing = h.awaitFirstAt(capturing) { it == AssistantState.Transcribing }
        val thinking = h.awaitFirstAt(transcribing) { it == AssistantState.Thinking }
        val speaking = h.awaitFirstAt(thinking) { it.isSpeakingPhase }
        val back = h.awaitFirstAt(speaking) { it == AssistantState.Listening }
        E2eMetrics.check("capture_ms", transcribing - capturing, "ms", "V-01")
        E2eMetrics.check("transcribe_ms", thinking - transcribing, "ms", "V-01")
        E2eMetrics.check("think_to_speech_ms", speaking - thinking, "ms", "V-01")
        E2eMetrics.check("speech_to_listening_ms", back - speaking, "ms", "V-01")
        E2eMetrics.check("turn_total_ms", back - capturing, "ms", "V-01")
        E2eMetrics.check("pss_after_turn_kb", E2eMetrics.pssKb(), "KB", "V-01")
    }

    /** V-02: fala sem a wake word e a wake word invertida (mesma energia, outra palavra) não disparam. */
    @Test
    fun v02_wakeInvalidaNaoAbreCaptura() {
        val h = harness()
        h.startListening()
        h.mic.enqueue(lowNoise(0.5f), frase2, lowNoise(0.5f, seed = 3), reversed(oiLume), lowNoise(0.5f, seed = 4), frase1, lowNoise(1f, seed = 9))
        h.drainMic()
        Thread.sleep(1_000)
        assertFalse("disparou captura sem wake word: ${h.seenStates()}", "Capturing" in h.seenStates())
        assertEquals(0, h.llm.requestCount)
        assertEquals(AssistantState.Listening, h.controller.state.value)
    }

    /** V-03: ruído alto (≈ -15 dBFS) não é falso positivo da wake word. */
    @Test
    fun v03_ruidoAltoNaoDisparaWake() {
        val h = harness()
        h.startListening()
        h.mic.enqueue(noise(10f, amplitude = 0.5f, seed = 11))
        h.drainMic()
        Thread.sleep(500)
        assertFalse("ruído disparou a wake word: ${h.seenStates()}", "Capturing" in h.seenStates())
        assertEquals(0, h.llm.requestCount)
    }

    /** V-04: silêncio longo (60 s de áudio) segue escutando, sem captura nem erro. */
    @Test
    fun v04_silencioLongoSegueEscutando() {
        val h = harness()
        h.startListening()
        h.mic.enqueue(lowNoise(60f, seed = 21))
        h.drainMic(timeoutMs = 90_000)
        assertEquals(AssistantState.Listening, h.controller.state.value)
        assertFalse("Capturing" in h.seenStates())
        assertEquals(null, h.controller.notice.value)
    }

    /** V-05: wake word e ninguém fala: prazo sem fala (6 s) avisa com tom e volta a escutar. */
    @Smoke
    @Test
    fun v05_wakeSemComandoExpiraComAviso() {
        val h = harness()
        h.startListening()
        h.mic.enqueue(lowNoise(0.5f), oiLume, lowNoise(10f, seed = 12))
        h.awaitState(30_000) { it is AssistantState.Capturing }
        val notice = h.awaitNotice(30_000)
        assertEquals(AssistantController.NOTICE_NO_SPEECH, notice)
        h.awaitState(15_000) { it == AssistantState.Listening }
        assertEquals(0, h.llm.requestCount)
        assertTrue("sem tom de erro", h.cues.errors.get() >= 1)
        assertTrue("sem bipe de escuta", h.cues.wakes.get() >= 1)
    }

    /**
     * V-06: wake word seguida só de ruído (sem palavras): o caminho não pode travar nem mandar lixo
     * ao LLM. Silero costuma ignorar o ruído (aviso "não ouvi"); se segmentar, o Whisper tende a
     * devolver vazio ("não entendi"). Aceita os dois; uma alucinação do Whisper vai ao log.
     */
    @Test
    fun v06_wakeSeguidaDeRuidoNaoTrava() {
        val h = harness()
        h.llm.enqueueSse("Ok.")
        h.startListening()
        h.mic.enqueue(lowNoise(0.5f), oiLume, noise(4f, amplitude = 0.08f, seed = 13), lowNoise(8f, seed = 14))
        h.awaitState(30_000) { it is AssistantState.Capturing }
        h.awaitState(60_000) { it == AssistantState.Listening }
        val notice = h.controller.notice.value
        e2eLog("V-06: aviso=$notice usuário=${h.userTexts()} pedidos=${h.llm.requestCount}")
        if (h.llm.requestCount == 0) {
            assertTrue(
                "aviso inesperado: $notice",
                notice == AssistantController.NOTICE_NO_SPEECH || notice == AssistantController.NOTICE_EMPTY_TRANSCRIPT,
            )
        } else {
            e2eLog("V-06: Whisper transcreveu ruído como '${h.userTexts()}' (alucinação registrada)")
        }
    }

    /** V-07: frase longa (~4 frases com pausas curtas < 0,5 s) vira um comando só, inteiro. */
    @Test
    fun v07_fraseLongaViraUmComandoInteiro() {
        val h = harness()
        h.llm.enqueueSse("Feito.")
        h.startListening()
        val gap = silence(0.2f)
        h.mic.enqueue(lowNoise(0.5f), oiLume, lowNoise(0.4f, seed = 5), frase1, gap, frase2, gap, frase3, gap, frase1, lowNoise(2f, seed = 6))
        h.awaitAssistantDone(1, timeoutMs = 180_000)
        val heard = norm(h.userTexts().single())
        e2eLog("V-07: '$heard'")
        assertTrue("faltou o começo: $heard", "tempo" in heard || "previsao" in heard)
        assertTrue("faltou o meio/fim: $heard", "luz" in heard || "sala" in heard || "musica" in heard)
        assertEquals(1, h.llm.requestCount)
    }

    /**
     * V-08: fala contínua além do teto do VAD (20 s): o comando é cortado no teto e segue (não
     * trava esperando silêncio). O resto da fala fica para depois (descartada ao fechar o mic).
     */
    @Test
    fun v08_falaAlemDoTetoECortadaESegue() {
        val h = harness()
        h.llm.enqueueSse("Entendi.")
        h.startListening()
        val gap = silence(0.15f)
        val long = concat(frase1, gap, frase2, gap, frase3, gap, frase1, gap, frase2, gap, frase3, gap, frase1)
        e2eLog("V-08: fala de ${long.size / STT_SAMPLE_RATE} s")
        h.mic.enqueue(lowNoise(0.5f), oiLume, lowNoise(0.3f, seed = 5), long, lowNoise(2f, seed = 6))
        h.awaitAssistantDone(1, timeoutMs = 240_000)
        h.awaitState(60_000) { it == AssistantState.Listening }
        assertTrue(h.userTexts().single().isNotBlank())
        assertEquals(1, h.llm.requestCount)
    }

    /**
     * V-09: barge-in (ADR 0031). Com o texto da resposta já completo e o TTS ainda falando, o KWS
     * volta a ouvir: um "oi, lume" cala a fala, a captura descarta o eco e o próximo comando vira
     * um turno novo (um pedido só, sem duplicar). A invocação do sistema também interrompe.
     */
    @Test
    fun v09_bargeInDuranteAFalaInterrompeECaptura() {
        val h = harness { E2eHarness(tts = RecordingSynthesizer(utteranceMs = 8_000)) }
        h.llm.enqueueSse("Primeira frase bem longa. ", "Segunda frase que não deve terminar.")
        h.llm.enqueueSse("Luz ligada.")
        h.llm.enqueueSse("Pronto.")
        h.startListening()
        h.mic.enqueue(lowNoise(0.5f), oiLume, lowNoise(0.4f, seed = 5), frase1, lowNoise(2f, seed = 6))
        h.awaitState(90_000) { it == AssistantState.SpeakingListening }
        waitFor(5_000, "KWS de volta durante a fala") { h.mic.isOpen }
        assertEquals("a resposta completa já está DONE", MessageStatus.DONE, h.controller.messages.value.last().status)
        val stopsBefore = h.tts.stopCount
        h.mic.enqueue(lowNoise(0.3f, seed = 7), oiLume, lowNoise(0.6f, seed = 9), frase2, lowNoise(2f, seed = 8))
        h.awaitState(30_000) { it is AssistantState.Capturing }
        assertTrue("TTS não foi interrompido pela wake word", h.tts.stopCount > stopsBefore)
        h.awaitAssistantDone(2, timeoutMs = 120_000)
        val heard = norm(h.userTexts().last())
        assertTrue("2º comando: $heard", "luz" in heard || "sala" in heard || "musica" in heard)
        assertEquals("um pedido por turno", 2, h.llm.requestCount)

        // Invocação explícita durante a fala da 2ª resposta também corta o TTS e captura.
        h.awaitState(60_000) { it.isSpeakingPhase }
        val stops2 = h.tts.stopCount
        h.mic.enqueue(lowNoise(0.6f, seed = 10), frase1, lowNoise(2f, seed = 11))
        h.controller.invoke()
        h.awaitState(10_000) { it is AssistantState.Capturing }
        assertTrue("TTS não foi interrompido pela invocação", h.tts.stopCount > stops2)
        h.awaitAssistantDone(3, timeoutMs = 120_000)
        assertEquals(3, h.llm.requestCount)
    }

    /**
     * V-15: texto digitado durante a fala de uma resposta completa (ADR 0031): é aceito na hora,
     * cala a fala e a nova resposta fica só na tela (sem TTS), com a escuta seguindo depois.
     */
    @Test
    fun v15_textoDigitadoDuranteAFalaInterrompeERespondeSoNaTela() {
        val h = harness { E2eHarness(tts = RecordingSynthesizer(utteranceMs = 8_000)) }
        h.llm.enqueueSse("Uma resposta falada e comprida. ", "Que ainda está tocando.")
        h.llm.enqueueSse("Resposta só na tela.")
        h.startListening()
        h.mic.enqueue(lowNoise(0.5f), oiLume, lowNoise(0.4f, seed = 5), frase1, lowNoise(2f, seed = 6))
        h.awaitState(90_000) { it == AssistantState.SpeakingListening }
        val spokenBefore = h.tts.spoken.toList()
        val stopsBefore = h.tts.stopCount
        h.controller.submitText("e amanhã?")
        h.awaitAssistantDone(2, timeoutMs = 60_000)
        h.awaitState(30_000) { it == AssistantState.Listening }
        assertTrue("fala anterior não parou", h.tts.stopCount > stopsBefore)
        assertEquals("texto digitado não fala", spokenBefore, h.tts.spoken.toList())
        assertEquals("Resposta só na tela.", h.controller.messages.value.last().text)
        assertEquals(null, h.controller.notice.value)
        assertEquals(2, h.llm.requestCount)
    }

    /** V-10: troca de configurações com a escuta ligada vale no próximo turno, sem reiniciar. */
    @Test
    fun v10_trocaDeConfiguracaoEmTempoDeExecucao() {
        val h = harness()
        FakeLlmServer().use { other ->
            h.llm.enqueueSse("Resposta do servidor A.")
            h.startListening()
            h.controller.submitText("primeira")
            h.awaitAssistantDone(1)
            h.awaitState(30_000) { it == AssistantState.Listening }

            // LLM em outro servidor/modelo e STT pelo LiteLLM (mesma URL), tudo em tempo de execução.
            h.currentSettings = other.settings(model = "modelo-b").copy(sttMode = com.tiago.androidassistant.data.SttMode.LITELLM)
            other.enqueue(okhttp3.mockwebserver.MockResponse().setHeader("Content-Type", "application/json").setBody("{\"text\":\"acende a luz da cozinha\"}"))
            other.enqueueSse("Resposta do servidor B.")
            h.mic.enqueue(lowNoise(0.5f), oiLume, lowNoise(0.4f, seed = 5), frase2, lowNoise(2f, seed = 6))
            h.awaitAssistantDone(2, timeoutMs = 120_000)

            assertEquals("servidor A não recebe mais nada", 1, h.llm.requestCount)
            assertEquals(2, other.requestCount)
            val stt = other.server.takeRequest()
            assertTrue("STT remoto: ${stt.path}", stt.path!!.endsWith("/v1/audio/transcriptions"))
            val chat = org.json.JSONObject(other.server.takeRequest().body.readUtf8())
            assertEquals("modelo-b", chat.getString("model"))
            assertEquals("acende a luz da cozinha", h.userTexts().last())
            assertEquals("Resposta do servidor B.", h.controller.messages.value.last().text)
        }
    }
}
