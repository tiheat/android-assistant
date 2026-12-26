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
import com.tiago.androidassistant.audio.wake.MwwConfig
import com.tiago.androidassistant.audio.wake.WakeWordDetector
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.Flow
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

/**
 * Modelos e motores on-device por etapa ([VoiceEngineLoader]): a wake word "oi, lume"
 * (microWakeWord v3, experimental; modelo de 61 KB dentro do APK, sem download) e Whisper +
 * Silero (~104 MB, baixados com progresso); cria cada motor fora da main thread.
 *
 * A1 (vazamento): a criação nativa não é interrompível. O resultado fica fora do
 * withContext(NonCancellable): se o chamador foi cancelado, a volta para o dispatcher dele
 * (retomada cancelável) lança CancellationException e descartaria o valor — então o motor
 * recém-criado é fechado aqui.
 */
class SherpaVoiceEngineLoader(
    private val sttModels: ModelStore,
    /** Lido a cada carga do detector (permite calibrar limiar/refratário sem recompilar). */
    private val wakeConfig: () -> MwwConfig = { MwwConfig() },
    /** Criação do detector "oi, lume" (bloqueante, nativo: LiteRT). Trocável nos testes JVM. */
    private val wakeFactory: (MwwConfig) -> WakeWordDetector,
    private val vadConfig: VadConfig = VadConfig(),
    private val sttBytes: Long = SttModelCatalog.DEFAULT.totalBytes,
    private val dispatcher: CoroutineDispatcher = Dispatchers.Default,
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

    // Cargas saudáveis correm em paralelo (VAD e Whisper). O mutex e a geração só
    // coordenam o caminho de reparo quando uma carga nativa falha: quem chega depois
    // espera a reparação e recarrega em vez de relançar a falha antiga.
    private class ModelSetGate {
        val repairMutex = Mutex()
        val repairGeneration = AtomicLong()
    }

    private val sttGate = ModelSetGate()

    override fun requiresDownload(): Boolean = sttModels.refresh() !is ModelState.Ready

    /** Guard chamado a cada arquivo/bloco: aborta se a rede virar medida no meio do download. */
    private fun meteredGuard(): () -> Unit = {
        if (networkStatus.isActiveNetworkMetered()) {
            throw ModelLoadException(METERED_DOWNLOAD_DEFERRED_MESSAGE)
        }
    }

    override suspend fun ensureModels(onProgress: (Float?) -> Unit, downloadMode: ModelDownloadMode) {
        // O progresso mede só o que falta (a wake word vem no APK).
        val needsDownload = sttModels.refresh() !is ModelState.Ready
        // P2-8: restauração automática (boot/sticky/retry) não gasta ~104 MB em rede medida.
        // Modelos já presentes seguem sem rede; o uso manual passa ALLOW_METERED.
        val downloadGuard = if (downloadMode == ModelDownloadMode.UNMETERED_ONLY && needsDownload) {
            meteredGuard().also { it() }
        } else {
            null
        }
        coroutineScope {
            val progress = launch {
                sttModels.state.collect { s -> downloadProgress(s)?.let(onProgress) }
            }
            try {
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

    override suspend fun loadWake(): WakeWordDetector {
        val config = wakeConfig()
        log("microWakeWord \"oi, lume\" (experimental): limiar ${config.threshold}, refratário ${config.refractoryMs} ms")
        return create("palavra de ativação (oi, lume)") { wakeFactory(config) }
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

    /** Fração baixada do Whisper + Silero, ou `null` se nada está baixando agora. */
    private fun downloadProgress(stt: ModelState): Float? {
        if (stt !is ModelState.Downloading) return null
        return if (sttBytes <= 0) 0f else (stt.downloadedBytes.toFloat() / sttBytes).coerceIn(0f, 1f)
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
