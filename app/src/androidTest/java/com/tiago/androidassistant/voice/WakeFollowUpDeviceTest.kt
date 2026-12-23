package com.tiago.androidassistant.voice

import android.app.Activity
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.runner.lifecycle.ActivityLifecycleMonitorRegistry
import androidx.test.runner.lifecycle.Stage
import com.tiago.androidassistant.AppContainer
import com.tiago.androidassistant.audio.AudioCapture
import com.tiago.androidassistant.audio.concat
import com.tiago.androidassistant.audio.log
import com.tiago.androidassistant.audio.lowNoise
import com.tiago.androidassistant.audio.readWavAsset
import com.tiago.androidassistant.audio.stt.ModelStore
import com.tiago.androidassistant.audio.targetContext
import com.tiago.androidassistant.audio.tts.SpeechSynthesizer
import com.tiago.androidassistant.audio.tts.TtsEvent
import com.tiago.androidassistant.audio.wake.KwsModelStore
import com.tiago.androidassistant.audio.wake.OwwModelStore
import com.tiago.androidassistant.audio.wake.WakeKeywords
import com.tiago.androidassistant.core.AssistantController
import com.tiago.androidassistant.core.AssistantState
import com.tiago.androidassistant.core.DeviceLock
import com.tiago.androidassistant.core.MessageRole
import com.tiago.androidassistant.core.MessageStatus
import com.tiago.androidassistant.core.Microphone
import com.tiago.androidassistant.core.SherpaVoiceEngineLoader
import com.tiago.androidassistant.core.WakeEngine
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
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.util.Collections
import java.util.concurrent.atomic.AtomicReference

/**
 * Continuidade da conversa pelo painel da wake word: "Hey Jarvis" com o app em segundo plano
 * abre o painel ([AssistActivity], origem wake); depois da resposta, um novo "Hey Jarvis" com o
 * painel aberto precisa abrir outro turno no MESMO painel, com o contexto da troca anterior.
 *
 * Motores reais (openWakeWord, Silero, Whisper) e o [AssistantController] do app (trocado no
 * [AppContainer] para o painel usar o mesmo); só o microfone (WAV), o LLM e o TTS são fakes.
 * Mexe no aparelho (papel de assistente, Home): só roda com `-e wakeSurface true`.
 * ```
 * adb shell am instrument -w -e wakeSurface true \
 *   -e class com.tiago.androidassistant.voice.WakeFollowUpDeviceTest \
 *   com.tiago.androidassistant.test/androidx.test.runner.AndroidJUnitRunner
 * ```
 */
@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(AndroidJUnit4::class)
class WakeFollowUpDeviceTest {

    /** Entrega o áudio em blocos de 100 ms enquanto aberto; fechado, o WAV "pausa". */
    private class WavMicrophone(private val audio: FloatArray, private val pacingMs: Long = 50) : Microphone {
        override val failures: Flow<String> = MutableSharedFlow()
        private val sink = AtomicReference<((FloatArray) -> Unit)?>(null)
        private var thread: Thread? = null

        @Volatile
        var position = 0

        @Volatile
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
                        FloatArray(chunk)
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
            val n = requests.size
            return flow { emit(ChatChunk("Resposta número $n.")) }
        }
    }

    /** "Fala" ~300 ms por trecho, sem depender do motor TTS do aparelho. */
    private class QuickSynth : SpeechSynthesizer {
        override val events = MutableSharedFlow<TtsEvent>(extraBufferCapacity = 16)
        override val isReady: StateFlow<Boolean> = MutableStateFlow(true)
        private val speaking = MutableStateFlow(false)
        override val isSpeaking: StateFlow<Boolean> = speaking

        override fun speak(text: String) {
            speaking.value = true
            Thread {
                Thread.sleep(300)
                speaking.value = false
                events.tryEmit(TtsEvent.Completed)
            }.start()
        }

        override fun stop() {
            speaking.value = false
        }

        override fun release() = Unit
    }

    private val instrumentation get() = InstrumentationRegistry.getInstrumentation()

    /** Silêncio entre a volta a escutar e o 2º "Hey Jarvis" (`-e gapSeconds`). */
    private val gapSeconds: Float get() = InstrumentationRegistry.getArguments().getString("gapSeconds")?.toFloatOrNull() ?: 2.5f
    private val pkg get() = targetContext.packageName
    private val enabled get() = InstrumentationRegistry.getArguments().getString("wakeSurface") == "true"

    private fun shell(cmd: String): String =
        instrumentation.uiAutomation.executeShellCommand(cmd).use { pfd ->
            android.os.ParcelFileDescriptor.AutoCloseInputStream(pfd).bufferedReader().readText()
        }

    private fun assistActivities(stage: Stage): List<Activity> {
        var found: List<Activity> = emptyList()
        instrumentation.runOnMainSync {
            found = ActivityLifecycleMonitorRegistry.getInstance().getActivitiesInStage(stage).filterIsInstance<AssistActivity>()
        }
        return found
    }

    private fun waitFor(timeoutMs: Long, what: String, condition: () -> Boolean) {
        val end = System.currentTimeMillis() + timeoutMs
        while (System.currentTimeMillis() < end) {
            if (condition()) return
            Thread.sleep(200)
        }
        throw AssertionError("tempo esgotado: $what")
    }

    @Before
    fun setUp() {
        assumeTrue("só com -e wakeSurface true (emulador)", enabled)
        shell("cmd role add-role-holder android.app.role.ASSISTANT $pkg 0")
        // Já era o assistente: o vínculo morreu com o processo anterior e o sistema demora a
        // refazer; trocar o papel força o vínculo neste processo.
        runCatching { waitFor(5_000, "vínculo") { AssistantInteractionService.active != null } }.onFailure {
            shell("cmd role remove-role-holder android.app.role.ASSISTANT $pkg 0")
            Thread.sleep(1_000)
            shell("cmd role add-role-holder android.app.role.ASSISTANT $pkg 0")
        }
        waitFor(20_000, "VoiceInteractionService vinculado") { AssistantInteractionService.active != null }
    }

    @After
    fun tearDown() {
        if (!enabled) return
        instrumentation.runOnMainSync {
            ActivityLifecycleMonitorRegistry.getInstance().getActivitiesInStage(Stage.RESUMED)
                .filterIsInstance<AssistActivity>().forEach { it.finish() }
        }
    }

    /** O painel (ViewModel do app) precisa usar o mesmo controlador do teste; devolve o anterior. */
    private fun installController(controller: AssistantController): Any? {
        val container = AppContainer.get(targetContext)
        val field = AppContainer::class.java.getDeclaredField("assistantController\$delegate")
        field.isAccessible = true
        val previous = field.get(container)
        field.set(container, lazyOf(controller))
        return previous
    }

    private fun restoreController(previous: Any?) {
        if (previous == null) return
        val container = AppContainer.get(targetContext)
        val field = AppContainer::class.java.getDeclaredField("assistantController\$delegate")
        field.isAccessible = true
        field.set(container, previous)
    }

    private fun showForWake() {
        android.os.Handler(android.os.Looper.getMainLooper()).post { SystemAssistantSurface(targetContext).showForWake() }
    }

    private fun finishPanels() {
        instrumentation.runOnMainSync {
            ActivityLifecycleMonitorRegistry.getInstance().getActivitiesInStage(Stage.RESUMED)
                .filterIsInstance<AssistActivity>().forEach { it.finish() }
        }
        waitFor(5_000, "painel fechado") { assistActivities(Stage.RESUMED).isEmpty() && !AppVisibility.isVisible }
    }

    /** O painel fechou (toque fora, tela apagada): o próximo "Hey Jarvis" abre outro. */
    @Test
    fun painelReabreNoProximoHeyJarvisDepoisDeFechado() {
        shell("input keyevent KEYCODE_WAKEUP")
        shell("wm dismiss-keyguard")
        shell("input keyevent KEYCODE_HOME")
        Thread.sleep(1_000)
        repeat(3) { i ->
            showForWake()
            waitFor(10_000, "painel #${i + 1} em RESUMED") { assistActivities(Stage.RESUMED).isNotEmpty() }
            Thread.sleep(500)
            finishPanels()
            Thread.sleep(500)
        }
    }

    @Test
    fun segundoHeyJarvisComOPainelAbertoAbreNovoTurno() = runBlocking {
        val turn1 = concat(
            lowNoise(1.5f),
            readWavAsset("wake/hey_jarvis_samantha.wav"),
            lowNoise(0.4f, seed = 5),
            readWavAsset("stt/frase1.wav"),
            lowNoise(2f, seed = 6),
        )
        // Depois da resposta o microfone reabre e o WAV continua daqui.
        val turn2 = concat(
            lowNoise(gapSeconds, seed = 7),
            readWavAsset("wake/hey_jarvis_daniel.wav"),
            lowNoise(0.4f, seed = 8),
            readWavAsset("stt/frase2.wav"),
            lowNoise(2f, seed = 9),
        )
        val mic = WavMicrophone(concat(turn1, turn2))
        val chat = FixedChat()
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default.limitedParallelism(1))
        val controller = AssistantController(
            scope = scope,
            engineLoader = SherpaVoiceEngineLoader(
                sttModels = ModelStore.create(targetContext),
                kwsModels = KwsModelStore.create(targetContext),
                keywordsFile = { WakeKeywords.materialize(targetContext) },
                owwModels = OwwModelStore.create(targetContext),
                wakeEngine = WakeEngine.OPEN_WAKE_WORD,
            ),
            microphone = mic,
            chatClient = chat,
            synthesizer = QuickSynth(),
            settings = { AppSettings(baseUrl = "http://fake.local", model = "fake") },
            log = { m, e -> log("controller: $m ${e ?: ""}") },
            surface = SystemAssistantSurface(targetContext),
            // Continuidade com o aparelho desbloqueado; a regra do bloqueio tem testes JVM.
            deviceLock = DeviceLock.Unlocked,
        )
        val previousController = installController(controller)
        val watcher = launch(Dispatchers.Default) { controller.state.collect { log("estado: $it") } }
        try {
            shell("input keyevent KEYCODE_WAKEUP")
            shell("wm dismiss-keyguard")
            shell("input keyevent KEYCODE_HOME")
            Thread.sleep(1_000)
            assertTrue("app deveria estar fora da tela", !AppVisibility.isVisible)

            // Segura o WAV até o KWS estar pronto (a 1ª carga pode baixar modelos).
            controller.start()
            withTimeout(600_000) { controller.state.first { it == AssistantState.Listening } }

            // 1º turno: abre o painel pela wake word.
            withTimeout(60_000) { controller.state.first { it is AssistantState.Capturing } }
            waitFor(15_000, "painel da wake word em RESUMED") { assistActivities(Stage.RESUMED).isNotEmpty() }
            withTimeout(60_000) {
                controller.messages.first { m -> m.count { it.role == MessageRole.ASSISTANT && it.status == MessageStatus.DONE } == 1 }
            }
            withTimeout(30_000) { controller.state.first { it == AssistantState.Listening } }
            log("1º turno: ${controller.messages.value} | aviso: ${controller.notice.value}")
            assertTrue("painel continua aberto depois da resposta", assistActivities(Stage.RESUMED).isNotEmpty())

            // 2º "Hey Jarvis" com o painel aberto: novo turno.
            withTimeout(60_000) { controller.state.first { it is AssistantState.Capturing } }
            withTimeout(60_000) {
                controller.messages.first { m -> m.count { it.role == MessageRole.ASSISTANT && it.status == MessageStatus.DONE } == 2 }
            }
            withTimeout(30_000) { controller.state.first { it == AssistantState.Listening } }
            log("2º turno: ${controller.messages.value} | aviso: ${controller.notice.value}")

            assertEquals(2, chat.requests.size)
            // O 2º pedido leva a troca anterior como contexto.
            assertEquals(
                listOf("user", "assistant", "user"),
                chat.requests[1].filter { it.role != "system" }.map { it.role },
            )
            assertEquals("um painel só", 1, assistActivities(Stage.RESUMED).size + assistActivities(Stage.PAUSED).size)
            assertEquals(3, mic.opens)
        } finally {
            try {
                controller.stop()
                withTimeout(10_000) { controller.state.first { it == AssistantState.Stopped } }
                watcher.cancel()
                scope.cancel()
            } finally {
                restoreController(previousController)
            }
        }
    }
}
