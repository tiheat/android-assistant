package com.tiago.androidassistant.core

import android.app.KeyguardManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.media.ToneGenerator
import android.os.PowerManager
import androidx.core.content.ContextCompat
import com.tiago.androidassistant.audio.AudioCapture
import com.tiago.androidassistant.audio.AudioCaptureState
import com.tiago.androidassistant.audio.AudioChunkListener
import com.tiago.androidassistant.audio.stt.ModelState
import com.tiago.androidassistant.audio.stt.ModelStore
import com.tiago.androidassistant.audio.stt.SherpaWhisperRecognizer
import com.tiago.androidassistant.audio.stt.SpeechRecognizer
import com.tiago.androidassistant.audio.stt.SttModelCatalog
import com.tiago.androidassistant.audio.vad.SherpaSileroVadEngine
import com.tiago.androidassistant.audio.vad.VadConfig
import com.tiago.androidassistant.audio.vad.VoiceActivityDetector
import com.tiago.androidassistant.audio.stt.WhisperModelFiles
import com.tiago.androidassistant.audio.wake.KwsModelCatalog
import com.tiago.androidassistant.audio.wake.KwsModelFiles
import com.tiago.androidassistant.audio.wake.OnnxOwwInference
import com.tiago.androidassistant.audio.wake.OpenWakeWordDetector
import com.tiago.androidassistant.audio.wake.OwwConfig
import com.tiago.androidassistant.audio.wake.OwwModelCatalog
import com.tiago.androidassistant.audio.wake.OwwModelFiles
import com.tiago.androidassistant.audio.wake.OwwModelState
import com.tiago.androidassistant.audio.wake.OwwModelStore
import com.tiago.androidassistant.audio.wake.KwsModelState
import com.tiago.androidassistant.audio.wake.KwsModelStore
import com.tiago.androidassistant.audio.wake.SherpaKwsWakeWordDetector
import com.tiago.androidassistant.audio.wake.WakeWordDetector
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File
import java.util.concurrent.atomic.AtomicLong

/** [Microphone] sobre o [AudioCapture] (um `AudioRecord` só, fan-out para um ouvinte). */
class AudioCaptureMicrophone(private val capture: AudioCapture) : Microphone {

    @Volatile
    private var sink: ((FloatArray) -> Unit)? = null

    // Só repassa erros que acontecem com o microfone aberto (o StateFlow repete o último).
    @Volatile
    private var open = false

    init {
        capture.addListener(AudioChunkListener { chunk -> sink?.invoke(chunk.samples) })
    }

    override val failures: Flow<String> = capture.state
        .filter { it is AudioCaptureState.Error && open }
        .map { (it as AudioCaptureState.Error).let { e -> "${e.message} (${e.error})" } }

    override fun start(onSamples: (FloatArray) -> Unit) {
        sink = onSamples
        open = true
        if (!capture.start()) {
            open = false
            sink = null
            val error = capture.state.value as? AudioCaptureState.Error
            throw MicrophoneException(error?.message ?: "Microfone indisponível")
        }
    }

    override fun stop() {
        open = false
        sink = null
        capture.stop() // espera a thread de captura: depois disso não há mais callbacks
    }
}

/** Falha ao baixar ou carregar os modelos on-device. */
class ModelLoadException(message: String, cause: Throwable? = null) : Exception(message, cause)

/** Aviso quando o download automático foi adiado por estar em rede medida. */
const val METERED_DOWNLOAD_DEFERRED_MESSAGE =
    "Download dos modelos adiado: aguardando Wi-Fi/rede não medida"

/** Motor da wake word "Hey Jarvis". */
enum class WakeEngine {
    /** openWakeWord hey_jarvis (ONNX; padrão do app: reconhece a voz real do usuário). */
    OPEN_WAKE_WORD,

    /** KWS open-vocabulary do sherpa-onnx (gigaspeech 3.3M); alternativa, só dispara bem com TTS/inglês nativo. */
    SHERPA_KWS,
}

/**
 * Modelos e motores on-device por etapa ([VoiceEngineLoader]): baixa os modelos da wake word
 * ([WakeEngine]: openWakeWord ~3,7 MB, padrão; ou KWS sherpa ~6 MB) e Whisper + Silero
 * (~104 MB) com progresso conjunto; cria cada motor fora da main thread.
 *
 * A1 (vazamento): a criação nativa não é interrompível. O resultado fica fora do
 * withContext(NonCancellable): se o chamador foi cancelado, a volta para o dispatcher dele
 * (retomada cancelável) lança CancellationException e descartaria o valor — então o motor
 * recém-criado é fechado aqui.
 */
class SherpaVoiceEngineLoader(
    private val sttModels: ModelStore,
    private val kwsModels: KwsModelStore,
    private val keywordsFile: () -> File,
    private val owwModels: OwwModelStore? = null,
    private val wakeEngine: WakeEngine = if (owwModels != null) WakeEngine.OPEN_WAKE_WORD else WakeEngine.SHERPA_KWS,
    /** Lido a cada carga do detector (permite calibrar o limiar sem recompilar). */
    private val owwConfig: () -> OwwConfig = { OwwConfig() },
    /** Cada score do openWakeWord (diagnóstico). */
    private val onWakeScore: ((Float) -> Unit)? = null,
    private val vadConfig: VadConfig = VadConfig(),
    private val kwsBytes: Long = KwsModelCatalog.DEFAULT.totalBytes,
    private val owwBytes: Long = OwwModelCatalog.DEFAULT.totalBytes,
    private val sttBytes: Long = SttModelCatalog.DEFAULT.totalBytes,
    private val dispatcher: CoroutineDispatcher = Dispatchers.Default,
    /** Criação dos motores (bloqueante, nativo). Trocáveis nos testes JVM. */
    private val wakeFactory: (KwsModelFiles) -> WakeWordDetector = { SherpaKwsWakeWordDetector(it, keywordsFile()) },
    private val owwFactory: (OwwModelFiles, OwwConfig) -> WakeWordDetector = { files, config ->
        OpenWakeWordDetector(OnnxOwwInference(files, config.numThreads), config, onWakeScore)
    },
    private val vadFactory: (File) -> VoiceActivityDetector = {
        VoiceActivityDetector(
            SherpaSileroVadEngine(it, vadConfig),
            vadConfig.windowSize,
            prerollSamples = vadConfig.prerollSamples,
            historySamples = vadConfig.historySamples,
        )
    },
    private val recognizerFactory: (WhisperModelFiles) -> SpeechRecognizer = { SherpaWhisperRecognizer(it) },
    private val networkStatus: NetworkStatus = NetworkStatus.Unmetered,
    private val log: (String) -> Unit = {},
) : VoiceEngineLoader {

    init {
        require(wakeEngine != WakeEngine.OPEN_WAKE_WORD || owwModels != null) { "openWakeWord sem OwwModelStore" }
    }

    private val wakeBytes: Long get() = if (wakeEngine == WakeEngine.OPEN_WAKE_WORD) owwBytes else kwsBytes

    // Cargas saudáveis correm em paralelo (VAD e Whisper). O mutex e a geração só
    // coordenam o caminho de reparo quando uma carga nativa falha: quem chega depois
    // espera a reparação e recarrega em vez de relançar a falha antiga.
    private class ModelSetGate {
        val repairMutex = Mutex()
        val repairGeneration = AtomicLong()
    }

    private val sttGate = ModelSetGate()
    private val kwsGate = ModelSetGate()
    private val owwGate = ModelSetGate()

    /** Estado do download dos modelos da wake word escolhida: (baixando?, bytes prontos). */
    private fun wakeProgress(): Flow<Pair<Boolean, Long>> = when (wakeEngine) {
        WakeEngine.OPEN_WAKE_WORD -> checkNotNull(owwModels).state.map {
            when (it) {
                is OwwModelState.Downloading -> true to it.downloadedBytes
                is OwwModelState.Ready -> false to owwBytes
                else -> false to 0L
            }
        }
        WakeEngine.SHERPA_KWS -> kwsModels.state.map {
            when (it) {
                is KwsModelState.Downloading -> true to it.downloadedBytes
                is KwsModelState.Ready -> false to kwsBytes
                else -> false to 0L
            }
        }
    }

    private fun wakeReady(): Boolean = when (wakeEngine) {
        WakeEngine.OPEN_WAKE_WORD -> checkNotNull(owwModels).refresh() is OwwModelState.Ready
        WakeEngine.SHERPA_KWS -> kwsModels.refresh() is KwsModelState.Ready
    }

    private suspend fun ensureWakeModels(downloadGuard: (() -> Unit)?) {
        when (wakeEngine) {
            WakeEngine.OPEN_WAKE_WORD -> checkNotNull(owwModels).ensureReady(downloadGuard)
            WakeEngine.SHERPA_KWS -> kwsModels.ensureReady(downloadGuard)
        }
    }

    override fun requiresDownload(): Boolean =
        !wakeReady() || sttModels.refresh() !is ModelState.Ready

    /** Guard chamado a cada arquivo/bloco: aborta se a rede virar medida no meio do download. */
    private fun meteredGuard(): () -> Unit = {
        if (networkStatus.isActiveNetworkMetered()) {
            throw ModelLoadException(METERED_DOWNLOAD_DEFERRED_MESSAGE)
        }
    }

    override suspend fun ensureModels(onProgress: (Float?) -> Unit, downloadMode: ModelDownloadMode) {
        // O progresso mede só o que falta: conjuntos já no disco não contam.
        val wakePresent = wakeReady()
        val sttPresent = sttModels.refresh() is ModelState.Ready
        val alreadyPresent = (if (wakePresent) wakeBytes else 0L) +
            (if (sttPresent) sttBytes else 0L)
        val needsDownload = !wakePresent || !sttPresent
        // P2-8: restauração automática (boot/sticky/retry) não gasta ~108 MB em rede medida.
        // Modelos já presentes seguem sem rede; o uso manual passa ALLOW_METERED.
        val downloadGuard = if (downloadMode == ModelDownloadMode.UNMETERED_ONLY && needsDownload) {
            meteredGuard().also { it() }
        } else {
            null
        }
        coroutineScope {
            val progress = launch {
                combine(wakeProgress(), sttModels.state) { w, s -> downloadProgress(w, s, alreadyPresent) }.collect { p ->
                    if (p != null) onProgress(p)
                }
            }
            try {
                ensureWakeModels(downloadGuard)
                sttModels.ensureReady(downloadGuard)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                throw ModelLoadException("Falha ao baixar os modelos: ${e.message ?: e.javaClass.simpleName}", e)
            } finally {
                progress.cancel()
            }
        }
        onProgress(null)
    }

    override suspend fun loadWake(): WakeWordDetector = when (wakeEngine) {
        WakeEngine.OPEN_WAKE_WORD -> {
            val store = checkNotNull(owwModels)
            withModelRecovery("palavra de ativação (openWakeWord)", owwGate, { store.discardIfCorrupt() }) {
                val files = models { store.ensureReady() }
                val config = owwConfig()
                log("openWakeWord: limiar ${config.threshold}")
                create("palavra de ativação (openWakeWord)") { owwFactory(files, config) }
            }
        }
        WakeEngine.SHERPA_KWS -> withModelRecovery(
            "palavra de ativação (KWS)",
            kwsGate,
            { kwsModels.discardIfCorrupt() },
        ) {
            val files = models { kwsModels.ensureReady() }
            create("palavra de ativação (KWS)") { wakeFactory(files) }
        }
    }

    override suspend fun loadVad(): VoiceActivityDetector = withModelRecovery(
        "VAD",
        sttGate,
        { sttModels.discardIfCorrupt() },
    ) {
        val paths = models { sttModels.ensureReady() }
        create("VAD") { vadFactory(paths.sileroVad) }
    }

    override suspend fun loadRecognizer(): SpeechRecognizer = withModelRecovery(
        "Whisper",
        sttGate,
        { sttModels.discardIfCorrupt() },
    ) {
        val paths = models { sttModels.ensureReady() }
        create("Whisper") { recognizerFactory(paths.whisper) }
    }

    /**
     * Fast path sem lock: a carga saudável roda em paralelo (VAD + Whisper). Só em falha
     * nativa adquire o mutex do conjunto; se outra chamada já reparou (geração mudou),
     * apenas recarrega; senão confere o SHA-256 uma vez, apaga o corrompido, baixa e recarrega.
     */
    private suspend fun <T> withModelRecovery(
        what: String,
        gate: ModelSetGate,
        discardIfCorrupt: suspend () -> Boolean,
        load: suspend () -> T,
    ): T {
        val generationBefore = gate.repairGeneration.get()
        return try {
            load()
        } catch (e: ModelLoadException) {
            gate.repairMutex.withLock {
                if (gate.repairGeneration.get() != generationBefore) {
                    log("$what: conjunto reparado por outra carga; recarregando")
                    return@withLock load()
                }
                if (!discardIfCorrupt()) throw e
                gate.repairGeneration.incrementAndGet()
                log("$what: modelo corrompido; baixando de novo")
                load()
            }
        }
    }

    private suspend fun <T> models(block: suspend () -> T): T = try {
        block()
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        throw ModelLoadException("Modelos indisponíveis: ${e.message ?: e.javaClass.simpleName}", e)
    }

    private suspend fun <T : AutoCloseable> create(what: String, factory: () -> T): T {
        var created: T? = null
        try {
            withContext(NonCancellable + dispatcher) {
                created = try {
                    factory()
                } catch (e: Throwable) {
                    // Inclui UnsatisfiedLinkError (lib nativa) — não pode derrubar o app.
                    throw ModelLoadException("Falha ao carregar $what: ${e.message ?: e.javaClass.simpleName}", e)
                }
            }
            currentCoroutineContext().ensureActive()
        } catch (e: CancellationException) {
            created?.let { runCatching { it.close() } }
            log("Carga cancelada: $what recém-criado fechado")
            throw e
        }
        return checkNotNull(created)
    }

    /** Fração baixada do que faltava, ou `null` se nada está baixando agora. */
    private fun downloadProgress(wake: Pair<Boolean, Long>, stt: ModelState, alreadyPresent: Long): Float? {
        val (wakeDownloading, wakeDone) = wake
        if (!wakeDownloading && stt !is ModelState.Downloading) return null
        val sttDone = when (stt) {
            is ModelState.Downloading -> stt.downloadedBytes
            is ModelState.Ready -> sttBytes
            else -> 0L
        }
        val toDownload = wakeBytes + sttBytes - alreadyPresent
        val done = wakeDone + sttDone - alreadyPresent
        return if (toDownload <= 0) 0f else (done.toFloat() / toDownload).coerceIn(0f, 1f)
    }
}

/**
 * Foco transitório com ducking (`USAGE_ASSISTANT`): a música de outro app abaixa da
 * wake word até a volta a escutar. Perder o foco (ligação, outro app) cancela a interação.
 */
class AndroidAudioFocus(context: Context) : AudioFocus {
    private val audioManager = context.applicationContext.getSystemService(AudioManager::class.java)
    private var request: AudioFocusRequest? = null

    @Synchronized
    override fun acquire(onLost: () -> Unit): Boolean {
        if (request != null) return true
        if (audioManager == null) return true // sem AudioManager: não há com quem disputar
        val req = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT_MAY_DUCK)
            .setAudioAttributes(
                AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_ASSISTANT)
                    .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                    .build(),
            )
            .setOnAudioFocusChangeListener { change ->
                if (change == AudioManager.AUDIOFOCUS_LOSS || change == AudioManager.AUDIOFOCUS_LOSS_TRANSIENT) {
                    onLost()
                }
            }
            .build()
        val result = runCatching { audioManager.requestAudioFocus(req) }
            .getOrDefault(AudioManager.AUDIOFOCUS_REQUEST_FAILED)
        // FAILED: ligação em curso ou app com foco exclusivo — não falar por cima.
        if (result != AudioManager.AUDIOFOCUS_REQUEST_GRANTED) return false
        request = req
        return true
    }

    @Synchronized
    override fun release() {
        val req = request ?: return
        request = null
        runCatching { audioManager?.abandonAudioFocusRequest(req) }
    }
}

/**
 * Bipe curto (120 ms, abaixo do `minSpeechDuration` do VAD) depois da wake word e um tom
 * grave de "negativo" (~350 ms) quando a interação falha.
 */
class ToneAudioCues : AudioCues {
    private val tone: ToneGenerator? by lazy {
        // 0..100 vira dB no ToneGenerator: 60 dava amplitude 0,1 (baixo demais com o
        // aparelho longe); 80 ≈ 0,3, relativo ao volume de mídia.
        runCatching { ToneGenerator(AudioManager.STREAM_MUSIC, TONE_VOLUME) }.getOrNull()
    }

    override fun onWake() {
        runCatching { tone?.startTone(ToneGenerator.TONE_PROP_BEEP, 120) }
    }

    override fun onError() {
        runCatching { tone?.startTone(ToneGenerator.TONE_PROP_NACK, 350) }
    }

    private companion object {
        const val TONE_VOLUME = 80
    }
}

/**
 * `PARTIAL_WAKE_LOCK` da sessão de escuta (inclusive Listening com a tela apagada). Não contado (acquire repetido não empilha) e com
 * teto de segurança [maxHoldMs], para nunca ficar preso se algum caminho esquecer o release.
 */
class AndroidCpuWakeLock(context: Context, private val maxHoldMs: Long = 10 * 60_000L) : CpuWakeLock {
    private val lock: PowerManager.WakeLock? = context.applicationContext
        .getSystemService(PowerManager::class.java)
        ?.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "Lume:listening")
        ?.apply { setReferenceCounted(false) }

    @Synchronized
    override fun acquire() {
        runCatching { lock?.acquire(maxHoldMs) }
    }

    @Synchronized
    override fun release() {
        runCatching { if (lock?.isHeld == true) lock.release() }
    }
}

/** Regras puras do [KeyguardDeviceLock] (testáveis na JVM). */
object DeviceLockPolicy {
    /**
     * Bloqueado = keyguard ativo (com ou sem senha), aparelho que exige credencial ou tela
     * apagada (no prazo de bloqueio automático o aparelho ainda pode estar fora das mãos do
     * dono). Conservador: valor desconhecido (`null`, serviço do sistema indisponível) conta
     * como bloqueado.
     */
    fun isLocked(keyguardLocked: Boolean?, deviceLocked: Boolean?, interactive: Boolean?): Boolean =
        keyguardLocked != false || deviceLocked != false || interactive != true

    /** Broadcasts que encerram o período de bloqueio atual (desbloqueio real ou tela apagada). */
    fun endsLockPeriod(action: String?): Boolean =
        action == Intent.ACTION_USER_PRESENT || action == Intent.ACTION_SCREEN_OFF
}

/**
 * [DeviceLock] pelo `KeyguardManager`/`PowerManager` ([DeviceLockPolicy.isLocked]). O período
 * de bloqueio é um contador incrementado por `ACTION_USER_PRESENT`/`ACTION_SCREEN_OFF`
 * (receiver dinâmico, vivo enquanto o processo existir; o histórico também só vive em memória).
 */
class KeyguardDeviceLock(context: Context) : DeviceLock {
    private val appContext = context.applicationContext
    private val keyguard = appContext.getSystemService(KeyguardManager::class.java)
    private val power = appContext.getSystemService(PowerManager::class.java)
    private val period = AtomicLong()

    /**
     * Avisado **depois** de o período mudar, na ordem dos broadcasts: `ACTION_USER_PRESENT`
     * (desbloqueio real, reserva do fluxo de desbloqueio) e `ACTION_SCREEN_OFF` (descarta o pedido
     * pendente). Ver [AssistantController.onDeviceUnlocked] (ADR 0026).
     */
    @Volatile
    var onLockEvent: ((action: String) -> Unit)? = null

    init {
        val receiver = object : BroadcastReceiver() {
            override fun onReceive(context: Context?, intent: Intent?) {
                val action = intent?.action
                if (DeviceLockPolicy.endsLockPeriod(action)) {
                    period.incrementAndGet()
                    action?.let { onLockEvent?.invoke(it) }
                }
            }
        }
        val filter = IntentFilter().apply {
            addAction(Intent.ACTION_USER_PRESENT)
            addAction(Intent.ACTION_SCREEN_OFF)
        }
        // Broadcasts do sistema chegam mesmo com NOT_EXPORTED.
        ContextCompat.registerReceiver(appContext, receiver, filter, ContextCompat.RECEIVER_NOT_EXPORTED)
    }

    override fun isLocked(): Boolean = DeviceLockPolicy.isLocked(
        keyguardLocked = runCatching { keyguard?.isKeyguardLocked }.getOrNull(),
        deviceLocked = runCatching { keyguard?.isDeviceLocked }.getOrNull(),
        interactive = runCatching { power?.isInteractive }.getOrNull(),
    )

    override fun lockPeriod(): Long = period.get()
}
