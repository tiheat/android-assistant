package com.tiago.androidassistant.e2e

import android.graphics.Bitmap
import android.os.Build
import android.os.ParcelFileDescriptor
import android.util.Log
import androidx.test.platform.app.InstrumentationRegistry
import com.tiago.androidassistant.AppContainer
import com.tiago.androidassistant.TestHooks
import com.tiago.androidassistant.audio.AudioCapture
import com.tiago.androidassistant.audio.stt.STT_SAMPLE_RATE
import com.tiago.androidassistant.audio.targetContext
import com.tiago.androidassistant.audio.tts.SpeechSynthesizer
import com.tiago.androidassistant.audio.tts.TtsEvent
import com.tiago.androidassistant.core.AssistantConfig
import com.tiago.androidassistant.core.AssistantController
import com.tiago.androidassistant.core.AssistantState
import com.tiago.androidassistant.core.AudioCues
import com.tiago.androidassistant.core.DeviceLock
import com.tiago.androidassistant.core.Microphone
import com.tiago.androidassistant.data.AppSettings
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.SocketPolicy
import org.json.JSONObject
import org.junit.rules.TestWatcher
import org.junit.runner.Description
import java.io.File
import java.util.Collections
import java.util.concurrent.ConcurrentLinkedQueue
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicReference
import kotlin.random.Random

/** Tag dos testes e2e no logcat: `adb logcat -s E2E`. */
const val E2E_TAG = "E2E"

/** Falando a resposta: com o texto ainda chegando ou já completo e a escuta liberada (ADR 0031). */
val AssistantState.isSpeakingPhase: Boolean
    get() = this == AssistantState.Speaking || this == AssistantState.SpeakingListening

fun e2eLog(message: String) {
    Log.i(E2E_TAG, message)
}

val instrumentationArgs get() = InstrumentationRegistry.getArguments()

/** Emulador do Android Studio/CI (heurística usada só para pular cenários que mexem no aparelho real). */
val isEmulator: Boolean
    get() = Build.FINGERPRINT.contains("generic") || Build.FINGERPRINT.contains("emulator") ||
        Build.HARDWARE.contains("ranchu") || Build.HARDWARE.contains("goldfish") ||
        Build.PRODUCT.contains("sdk")

/** Comando de shell com o usuário `shell` (UiAutomation), devolvendo a saída. */
fun shell(cmd: String): String =
    InstrumentationRegistry.getInstrumentation().uiAutomation.executeShellCommand(cmd).use { pfd ->
        ParcelFileDescriptor.AutoCloseInputStream(pfd).bufferedReader().readText()
    }

fun waitFor(timeoutMs: Long, what: String, condition: () -> Boolean) {
    val end = System.currentTimeMillis() + timeoutMs
    while (System.currentTimeMillis() < end) {
        if (condition()) return
        Thread.sleep(100)
    }
    throw AssertionError("tempo esgotado ($timeoutMs ms): $what")
}

/**
 * Concede microfone (e notificações no Android 13+) pelo shell. Conceder não reinicia o processo;
 * **revogar** mata o app (e o teste junto), por isso o cenário "permissão negada" roda num passe
 * próprio com a permissão já revogada (`E2ePermissionDeniedDeviceTest`).
 */
fun grantRuntimePermissions() {
    val pkg = targetContext.packageName
    shell("pm grant $pkg android.permission.RECORD_AUDIO")
    if (Build.VERSION.SDK_INT >= 33) shell("pm grant $pkg android.permission.POST_NOTIFICATIONS")
}

/** Acende a tela, tira o keyguard (sem senha) e vai para a Home. */
fun wakeAndUnlock() {
    shell("input keyevent KEYCODE_WAKEUP")
    shell("wm dismiss-keyguard")
    Thread.sleep(300)
}

/** Ruído branco uniforme com [amplitude] de pico (0,3 ≈ -15 dBFS RMS: "ruído alto"). */
fun noise(seconds: Float, amplitude: Float, seed: Int = 1): FloatArray {
    val r = Random(seed)
    return FloatArray((seconds * STT_SAMPLE_RATE).toInt()) { (r.nextFloat() * 2 - 1) * amplitude }
}

/** Mistura [noise] por cima de [audio] (mesmo tamanho do áudio; o ruído se repete). */
fun mix(audio: FloatArray, noise: FloatArray): FloatArray =
    FloatArray(audio.size) { i -> (audio[i] + noise[i % noise.size]).coerceIn(-1f, 1f) }

fun reversed(audio: FloatArray): FloatArray = audio.reversedArray()

/**
 * Microfone fake alimentado por uma fila de áudio: cada bloco de 100 ms sai a cada [pacingMs]
 * (padrão 50 ms ≈ 2x tempo real) enquanto aberto; com a fila vazia entrega [filler]. Fechado, a
 * fila "pausa" (o que foi enfileirado espera a próxima abertura), como um WAV tocando só com o
 * microfone aberto. [fail] simula erro de leitura depois de aberto.
 */
class ScriptedMicrophone(
    private val pacingMs: Long = 50,
    private val filler: () -> FloatArray = { FloatArray(AudioCapture.DEFAULT_CHUNK_SAMPLES) },
) : Microphone {
    private val failureFlow = MutableSharedFlow<String>(extraBufferCapacity = 4)
    override val failures = failureFlow
    private val queue = ConcurrentLinkedQueue<FloatArray>()
    private val sink = AtomicReference<((FloatArray) -> Unit)?>(null)
    private var thread: Thread? = null
    private val openCount = AtomicInteger()

    val opens: Int get() = openCount.get()
    val isOpen: Boolean get() = sink.get() != null
    val pendingChunks: Int get() = queue.size

    /** Enfileira [audio] (PCM float 16 kHz) em blocos de 100 ms. */
    fun enqueue(vararg audio: FloatArray) {
        val chunk = AudioCapture.DEFAULT_CHUNK_SAMPLES
        for (part in audio) {
            var i = 0
            while (i < part.size) {
                queue.add(part.copyOfRange(i, minOf(i + chunk, part.size)))
                i += chunk
            }
        }
    }

    fun clear() = queue.clear()

    fun fail(message: String) {
        failureFlow.tryEmit(message)
    }

    @Synchronized
    override fun start(onSamples: (FloatArray) -> Unit) {
        if (sink.getAndSet(onSamples) != null) return
        openCount.incrementAndGet()
        thread = Thread({
            while (sink.get() != null) {
                val out = queue.poll() ?: filler()
                sink.get()?.invoke(out)
                Thread.sleep(pacingMs)
            }
        }, "ScriptedMic").apply { start() }
    }

    @Synchronized
    override fun stop() {
        sink.set(null)
        thread?.join(2_000)
        thread = null
    }
}

/**
 * TTS fake determinístico: cada [speak] "fala" por [utteranceMs] e emite os mesmos eventos do
 * motor real (fila, `Completed` ao esvaziar). [stop] interrompe sem `Completed`, como o real.
 */
class RecordingSynthesizer(var utteranceMs: Long = 200) : SpeechSynthesizer {
    private val _events = MutableSharedFlow<TtsEvent>(extraBufferCapacity = 64)
    override val events = _events
    override val isReady: StateFlow<Boolean> = MutableStateFlow(true)
    private val speaking = MutableStateFlow(false)
    override val isSpeaking: StateFlow<Boolean> = speaking

    val spoken: MutableList<String> = Collections.synchronizedList(mutableListOf())
    private val stops = AtomicInteger()
    val stopCount: Int get() = stops.get()

    /** Instante (elapsedRealtime) do primeiro trecho falado de cada resposta, para métricas. */
    @Volatile var firstSpeakAtMs: Long = 0
        private set

    private val pending = AtomicInteger()
    private val epoch = AtomicInteger()

    override fun speak(text: String) {
        if (text.isBlank()) return
        if (!speaking.value) firstSpeakAtMs = android.os.SystemClock.elapsedRealtime()
        spoken += text
        pending.incrementAndGet()
        speaking.value = true
        val myEpoch = epoch.get()
        val id = "u${spoken.size}"
        _events.tryEmit(TtsEvent.UtteranceStarted(id))
        Thread {
            Thread.sleep(utteranceMs)
            if (epoch.get() != myEpoch) return@Thread
            _events.tryEmit(TtsEvent.UtteranceCompleted(id))
            if (pending.decrementAndGet() == 0) {
                speaking.value = false
                _events.tryEmit(TtsEvent.Completed)
            }
        }.start()
    }

    override fun stop() {
        stops.incrementAndGet()
        epoch.incrementAndGet()
        pending.set(0)
        speaking.value = false
    }

    override fun release() = stop()
}

/** Bipes contados (sem som). */
class CountingCues : AudioCues {
    val wakes = AtomicInteger()
    val errors = AtomicInteger()
    override fun onWake() {
        wakes.incrementAndGet()
    }

    override fun onError() {
        errors.incrementAndGet()
    }
}

/**
 * Servidor LLM fake OpenAI-compatible (SSE) com MockWebServer, no mesmo processo do app: o
 * `OpenAiChatClient` real fala com ele por `http://127.0.0.1` (cleartext só no debug).
 */
class FakeLlmServer : AutoCloseable {
    val server = MockWebServer().apply { start() }

    val baseUrl: String get() = server.url("/").toString().trimEnd('/')

    fun settings(model: String = "fake-model", extra: (AppSettings) -> AppSettings = { it }): AppSettings =
        extra(AppSettings(baseUrl = baseUrl, model = model, systemPrompt = "Responda curto."))

    val requestCount: Int get() = server.requestCount

    /** Corpo JSON do próximo pedido recebido (espera até [timeoutMs]). */
    fun takeRequestJson(timeoutMs: Long = 5_000): JSONObject? =
        server.takeRequest(timeoutMs, TimeUnit.MILLISECONDS)?.body?.readUtf8()?.let(::JSONObject)

    fun enqueue(response: MockResponse) = server.enqueue(response)

    fun enqueueSse(vararg deltas: String, done: Boolean = true) = enqueue(sse(*deltas, done = done))

    override fun close() {
        runCatching { server.shutdown() }
    }

    companion object {
        fun sseBody(vararg deltas: String, done: Boolean = true): String = buildString {
            for (d in deltas) {
                append("data: ")
                append(JSONObject().put("choices", org.json.JSONArray().put(JSONObject().put("delta", JSONObject().put("content", d)))))
                append("\n\n")
            }
            if (done) append("data: [DONE]\n\n")
        }

        fun sse(vararg deltas: String, done: Boolean = true): MockResponse = MockResponse()
            .setHeader("Content-Type", "text/event-stream")
            .setBody(sseBody(*deltas, done = done))

        /** SSE entregue devagar: [bytesPerPeriod] a cada [periodMs] (servidor lento, não travado). */
        fun slowSse(vararg deltas: String, bytesPerPeriod: Long = 32, periodMs: Long = 100): MockResponse =
            sse(*deltas).throttleBody(bytesPerPeriod, periodMs, TimeUnit.MILLISECONDS)

        /** Cai no meio do corpo: o MockWebServer fecha o socket depois de metade do SSE. */
        fun dropMidStream(vararg deltas: String): MockResponse = MockResponse()
            .setHeader("Content-Type", "text/event-stream")
            .setChunkedBody(sseBody(*deltas, done = true), 16)
            .setSocketPolicy(SocketPolicy.DISCONNECT_DURING_RESPONSE_BODY)

        fun http(status: Int, body: String = "{\"error\":{\"message\":\"erro $status\"}}"): MockResponse =
            MockResponse().setResponseCode(status).setHeader("Content-Type", "application/json").setBody(body)

        /** Formato do LiteLLM quando o orçamento (max_budget) da chave/usuário estoura. */
        const val LITELLM_BUDGET_BODY =
            "{\"error\":{\"message\":\"Budget has been exceeded! Current cost: 1.02, Max budget: 1.0\"," +
                "\"type\":\"budget_exceeded\",\"param\":null,\"code\":\"400\"}}"

        fun budgetExceeded(): MockResponse = http(422, LITELLM_BUDGET_BODY)

        /** Aceita a conexão e não responde nada (LLM travado). */
        fun noResponse(): MockResponse = MockResponse().setSocketPolicy(SocketPolicy.NO_RESPONSE)
    }
}

/**
 * Monta o controlador do próprio app ([AppContainer], motores reais com os modelos semeados) com
 * as peças fakes por [TestHooks] (debug-only): microfone de WAV, TTS fake e LLM no
 * [FakeLlmServer]. É o mesmo controlador que serviço, painel e tela principal usam.
 */
class E2eHarness(
    val mic: ScriptedMicrophone = ScriptedMicrophone(),
    val tts: RecordingSynthesizer = RecordingSynthesizer(),
    val llm: FakeLlmServer = FakeLlmServer(),
    val cues: CountingCues = CountingCues(),
    config: AssistantConfig? = null,
    deviceLock: DeviceLock? = DeviceLock.Unlocked,
    settings: (FakeLlmServer) -> AppSettings = { it.settings() },
) : AutoCloseable {
    /** Trocável em tempo de execução (cenário de troca de configurações). */
    @Volatile var currentSettings: AppSettings = settings(llm)

    val states: MutableList<AssistantState> = Collections.synchronizedList(mutableListOf())

    /** (elapsedRealtime, estado) de cada transição, para as métricas por etapa. */
    val timeline: MutableList<Pair<Long, AssistantState>> = Collections.synchronizedList(mutableListOf())

    /** Instante da primeira transição para um estado que satisfaz [predicate] depois de [afterMs]. */
    fun firstAt(afterMs: Long = 0, predicate: (AssistantState) -> Boolean): Long? =
        synchronized(timeline) { timeline.firstOrNull { it.first >= afterMs && predicate(it.second) }?.first }

    /** Como [firstAt], esperando o coletor da linha do tempo registrar a transição (até [timeoutMs]). */
    fun awaitFirstAt(afterMs: Long = 0, timeoutMs: Long = 5_000, predicate: (AssistantState) -> Boolean): Long {
        waitFor(timeoutMs, "transição na linha do tempo") { firstAt(afterMs, predicate) != null }
        return firstAt(afterMs, predicate)!!
    }

    /** Classes de estado vistas (ex.: "Capturing"), na ordem. */
    fun seenStates(): List<String> = synchronized(states) { states.map { it::class.simpleName.orEmpty() }.distinct() }

    init {
        TestHooks.install {
            microphone = mic
            synthesizer = tts
            this.cues = this@E2eHarness.cues
            this.settings = { currentSettings }
            this.deviceLock = deviceLock
            assistantConfig = config
        }
    }

    val controller: AssistantController = AppContainer.get(targetContext).assistantController

    private val watcherScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    init {
        watcherScope.launch {
            controller.state.collect { s ->
                states += s
                timeline += android.os.SystemClock.elapsedRealtime() to s
                e2eLog("estado: $s")
            }
        }
    }

    fun awaitState(timeoutMs: Long, predicate: (AssistantState) -> Boolean): AssistantState = runBlocking {
        withTimeout(timeoutMs) { controller.state.first(predicate) }
    }

    private var screen: androidx.test.core.app.ActivityScenario<com.tiago.androidassistant.MainActivity>? = null

    /**
     * Liga a escuta contínua e espera [AssistantState.Listening] (KWS carregado). Com
     * [foreground] abre antes a tela principal: no Android 15+ o foco de áudio só é concedido a
     * app em primeiro plano ou com serviço em foreground (em produção a escuta roda sempre no
     * FGS ou com o painel/tela visível); sem isso a resposta ficaria "só na tela" e sem tons.
     */
    fun startListening(timeoutMs: Long = 180_000, foreground: Boolean = true) {
        if (foreground && screen == null) {
            wakeAndUnlock()
            screen = androidx.test.core.app.ActivityScenario.launch(com.tiago.androidassistant.MainActivity::class.java)
        }
        controller.start()
        awaitState(timeoutMs) { it == AssistantState.Listening }
    }

    fun awaitNotice(timeoutMs: Long, predicate: (String) -> Boolean = { true }): String = runBlocking {
        withTimeout(timeoutMs) { controller.notice.first { it != null && predicate(it) }!! }
    }

    override fun close() {
        try {
            controller.stop()
            runCatching { awaitState(15_000) { it == AssistantState.Stopped || it is AssistantState.Error } }
        } finally {
            watcherScope.cancel()
            runCatching { screen?.close() }
            controller.clearConversation()
            TestHooks.reset()
            llm.close()
        }
    }
}

/**
 * Em falha: screenshot, logcat recente, estado de serviços/notificações e a pilha em
 * `files/e2e-artifacts/` do app (o CI puxa com `run-as` e publica como artifact). Marca início
 * e fim de cada teste no logcat (`E2E`).
 */
class FailureArtifactsRule : TestWatcher() {
    override fun starting(description: Description) {
        e2eLog("INÍCIO ${description.className}#${description.methodName}")
    }

    override fun finished(description: Description) {
        e2eLog("FIM ${description.className}#${description.methodName}")
    }

    override fun failed(e: Throwable, description: Description) {
        val dir = artifactsDir().apply { mkdirs() }
        val name = "${description.testClass?.simpleName ?: description.className}_${description.methodName}"
        runCatching { File(dir, "$name.txt").writeText(e.stackTraceToString()) }
        runCatching {
            InstrumentationRegistry.getInstrumentation().uiAutomation.takeScreenshot()?.let { bmp ->
                File(dir, "$name.png").outputStream().use { bmp.compress(Bitmap.CompressFormat.PNG, 90, it) }
            }
        }
        runCatching { File(dir, "$name.logcat.txt").writeText(shell("logcat -d -v threadtime -t 4000")) }
        runCatching {
            File(dir, "$name.dumpsys.txt").writeText(
                shell("dumpsys activity services ${targetContext.packageName}") +
                    "\n----- notification\n" + shell("dumpsys notification --noredact"),
            )
        }
        e2eLog("FALHA $name: artefatos em ${dir.absolutePath}")
    }

    companion object {
        fun artifactsDir(): File = File(targetContext.filesDir, "e2e-artifacts")
    }
}
