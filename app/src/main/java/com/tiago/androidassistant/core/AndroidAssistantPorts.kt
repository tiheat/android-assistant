package com.tiago.androidassistant.core

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.media.ToneGenerator
import android.os.PowerManager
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
import kotlinx.coroutines.withContext
import java.io.File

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

/**
 * Modelos e motores sherpa-onnx por etapa ([VoiceEngineLoader]): baixa KWS (~6 MB) e
 * Whisper + Silero (~104 MB) com progresso conjunto; cria cada motor fora da main thread.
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
    private val vadConfig: VadConfig = VadConfig(),
    private val kwsBytes: Long = KwsModelCatalog.DEFAULT.totalBytes,
    private val sttBytes: Long = SttModelCatalog.DEFAULT.totalBytes,
    private val dispatcher: CoroutineDispatcher = Dispatchers.Default,
    /** Criação dos motores (bloqueante, nativo). Trocáveis nos testes JVM. */
    private val wakeFactory: (KwsModelFiles) -> WakeWordDetector = { SherpaKwsWakeWordDetector(it, keywordsFile()) },
    private val vadFactory: (File) -> VoiceActivityDetector = {
        VoiceActivityDetector(SherpaSileroVadEngine(it, vadConfig), vadConfig.windowSize)
    },
    private val recognizerFactory: (WhisperModelFiles) -> SpeechRecognizer = { SherpaWhisperRecognizer(it) },
    private val log: (String) -> Unit = {},
) : VoiceEngineLoader {

    override suspend fun ensureModels(onProgress: (Float?) -> Unit) {
        // O progresso mede só o que falta: conjuntos já no disco não contam.
        val alreadyPresent = (if (kwsModels.refresh() is KwsModelState.Ready) kwsBytes else 0L) +
            (if (sttModels.refresh() is ModelState.Ready) sttBytes else 0L)
        coroutineScope {
            val progress = launch {
                combine(kwsModels.state, sttModels.state) { k, s -> downloadProgress(k, s, alreadyPresent) }.collect { p ->
                    if (p != null) onProgress(p)
                }
            }
            try {
                kwsModels.ensureReady()
                sttModels.ensureReady()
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
        val files = models { kwsModels.ensureReady() }
        return create("palavra de ativação") { wakeFactory(files) }
    }

    override suspend fun loadVad(): VoiceActivityDetector {
        val paths = models { sttModels.ensureReady() }
        return create("VAD") { vadFactory(paths.sileroVad) }
    }

    override suspend fun loadRecognizer(): SpeechRecognizer {
        val paths = models { sttModels.ensureReady() }
        return create("Whisper") { recognizerFactory(paths.whisper) }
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
    private fun downloadProgress(kws: KwsModelState, stt: ModelState, alreadyPresent: Long): Float? {
        if (kws !is KwsModelState.Downloading && stt !is ModelState.Downloading) return null
        val kwsDone = when (kws) {
            is KwsModelState.Downloading -> kws.downloadedBytes
            is KwsModelState.Ready -> kwsBytes
            else -> 0L
        }
        val sttDone = when (stt) {
            is ModelState.Downloading -> stt.downloadedBytes
            is ModelState.Ready -> sttBytes
            else -> 0L
        }
        val toDownload = kwsBytes + sttBytes - alreadyPresent
        val done = kwsDone + sttDone - alreadyPresent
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
        ?.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "AndroidAssistant:listening")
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
