package com.tiago.androidassistant.core

import com.tiago.androidassistant.e2e.Full
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.tiago.androidassistant.audio.AudioCapture
import com.tiago.androidassistant.audio.concat
import com.tiago.androidassistant.audio.log
import com.tiago.androidassistant.audio.lowNoise
import com.tiago.androidassistant.audio.readWavAsset
import com.tiago.androidassistant.audio.stt.ModelStore
import com.tiago.androidassistant.audio.targetContext
import com.tiago.androidassistant.audio.tts.AndroidTtsSynthesizer
import com.tiago.androidassistant.audio.wake.KwsModelStore
import com.tiago.androidassistant.audio.wake.OwwModelStore
import com.tiago.androidassistant.audio.wake.WakeKeywords
import com.tiago.androidassistant.data.AppSettings
import com.tiago.androidassistant.llm.ChatChunk
import com.tiago.androidassistant.llm.ChatClient
import com.tiago.androidassistant.llm.ChatMessage
import com.tiago.androidassistant.llm.LlmConfig
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.text.Normalizer
import java.util.Collections
import java.util.concurrent.atomic.AtomicReference

/**
 * Loop de voz inteiro no device com os motores reais (KWS + Silero + Whisper +
 * TextToSpeech) e o [AssistantController] real. Só o microfone (WAV "Hey Jarvis" +
 * frase em pt-BR, em tempo ~2x real) e o LLM (resposta fixa) são fakes.
 * Resultados: `adb logcat -s SttDevice`.
 */
@OptIn(ExperimentalCoroutinesApi::class)
@Full
@RunWith(AndroidJUnit4::class)
class VoicePipelineDeviceTest {

    /** Entrega o áudio em blocos de 100 ms a cada [pacingMs] enquanto aberto. */
    private class WavMicrophone(private val audio: FloatArray, private val pacingMs: Long = 50) : Microphone {
        override val failures: Flow<String> = MutableSharedFlow()
        private val sink = AtomicReference<((FloatArray) -> Unit)?>(null)
        private var thread: Thread? = null
        @Volatile
        var position = 0
        var opens = 0

        override fun start(onSamples: (FloatArray) -> Unit) {
            opens++
            sink.set(onSamples)
            thread = Thread {
                val chunk = AudioCapture.DEFAULT_CHUNK_SAMPLES
                while (sink.get() != null) {
                    val out = if (position < audio.size) {
                        audio.copyOfRange(position, minOf(position + chunk, audio.size)).also { position += chunk }
                    } else {
                        FloatArray(chunk) // depois do WAV: silêncio
                    }
                    sink.get()?.invoke(out)
                    Thread.sleep(pacingMs)
                }
            }.apply { start() }
        }

        override fun stop() {
            sink.set(null)
            thread?.join(2_000)
            thread = null
        }
    }

    private class FixedChat : ChatClient {
        val requests = Collections.synchronizedList(mutableListOf<List<ChatMessage>>())
        override fun streamChat(config: LlmConfig, messages: List<ChatMessage>): Flow<ChatChunk> {
            requests += messages
            return flow {
                emit(ChatChunk("Amanhã deve fazer sol "))
                emit(ChatChunk("em São Paulo. Quer saber mais?"))
            }
        }
    }

    private fun norm(s: String) = Normalizer.normalize(s.lowercase(), Normalizer.Form.NFD)
        .replace(Regex("\\p{M}"), "")

    @Test
    fun heyJarvisMaisComandoPassaPorTodosOsEstados() = runBlocking {
        val audio = concat(
            lowNoise(1f),
            readWavAsset("wake/hey_jarvis_alloy.wav"),
            lowNoise(0.4f, seed = 5),
            readWavAsset("stt/frase1.wav"),
            lowNoise(2f, seed = 6),
        )
        val mic = WavMicrophone(audio)
        val chat = FixedChat()
        val tts = AndroidTtsSynthesizer(targetContext)
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default.limitedParallelism(1))
        val controller = AssistantController(
            scope = scope,
            engineLoader = SherpaVoiceEngineLoader(
                sttModels = ModelStore.create(targetContext),
                kwsModels = KwsModelStore.create(targetContext),
                keywordsFile = { WakeKeywords.materialize(targetContext) },
                // Mesmo motor do app: openWakeWord.
                owwModels = OwwModelStore.create(targetContext),
                wakeEngine = WakeEngine.OPEN_WAKE_WORD,
            ),
            microphone = mic,
            chatClient = chat,
            synthesizer = tts,
            settings = { AppSettings(baseUrl = "http://fake.local", model = "fake", systemPrompt = "Responda curto.") },
            log = { m, e -> log("controller: $m ${e ?: ""}") },
            // Continuidade com o aparelho desbloqueado; a regra do bloqueio tem testes JVM.
            deviceLock = DeviceLock.Unlocked,
        )
        val states = Collections.synchronizedList(mutableListOf<AssistantState>())
        val watcher = launch(Dispatchers.Default) { controller.state.collect { states += it; log("estado: $it") } }
        try {
            val t0 = System.nanoTime()
            controller.start()
            // 1ª vez pode baixar os modelos (Wi-Fi do device).
            withTimeout(600_000) { controller.state.first { it == AssistantState.Listening } }
            log("pronto para ouvir em ${(System.nanoTime() - t0) / 1_000_000} ms")

            // Thinking -> Listening sem Speaking = TTS não falou (ex.: motor invisível no Android
            // 11, sem <queries>): falha na hora com o aviso do controlador, em vez de esperar 60 s.
            var thought = false
            val afterReply = withTimeout(60_000) {
                controller.state.first { s ->
                    if (s == AssistantState.Thinking) thought = true
                    s == AssistantState.Speaking || (thought && s == AssistantState.Listening)
                }
            }
            assertEquals(
                "voltou a ouvir sem falar (aviso: ${controller.notice.value}; estados: $states)",
                AssistantState.Speaking,
                afterReply,
            )
            withTimeout(60_000) { controller.state.first { it == AssistantState.Listening } }

            val messages = controller.messages.value
            log("conversa: $messages | aviso: ${controller.notice.value}")
            assertEquals(listOf(MessageRole.USER, MessageRole.ASSISTANT), messages.map { it.role })
            val heard = norm(messages[0].text)
            assertTrue("transcrição inesperada: ${messages[0].text}", "tempo" in heard || "previsao" in heard)
            assertEquals("Amanhã deve fazer sol em São Paulo. Quer saber mais?", messages[1].text)
            assertEquals(MessageStatus.DONE, messages[1].status)
            assertEquals(1, chat.requests.size)
            assertEquals(2, mic.opens) // reaberto depois da fala

            val seen = states.map { it::class.simpleName }.distinct()
            log("estados vistos: $seen")
            for (expected in listOf("Preparing", "Listening", "Capturing", "Transcribing", "Speaking")) {
                assertTrue("faltou $expected em $seen", expected in seen)
            }
        } finally {
            controller.stop()
            withTimeout(10_000) { controller.state.first { it == AssistantState.Stopped } }
            watcher.cancel()
            tts.release()
            scope.cancel()
        }
    }
}
