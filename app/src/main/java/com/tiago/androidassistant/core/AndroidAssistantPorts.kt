package com.tiago.androidassistant.core

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.media.ToneGenerator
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
import com.tiago.androidassistant.audio.wake.KwsModelCatalog
import com.tiago.androidassistant.audio.wake.KwsModelState
import com.tiago.androidassistant.audio.wake.KwsModelStore
import com.tiago.androidassistant.audio.wake.SherpaKwsWakeWordDetector
import com.tiago.androidassistant.audio.wake.WakeWordDetector
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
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
 * Garante os modelos (KWS ~6 MB, depois Whisper + Silero ~104 MB) com progresso
 * conjunto e cria os motores sherpa-onnx fora da main thread.
 */
class SherpaVoiceEngineLoader(
    private val sttModels: ModelStore,
    private val kwsModels: KwsModelStore,
    private val keywordsFile: () -> File,
    private val vadConfig: VadConfig = VadConfig(),
    private val kwsBytes: Long = KwsModelCatalog.DEFAULT.totalBytes,
    private val sttBytes: Long = SttModelCatalog.DEFAULT.totalBytes,
    private val dispatcher: CoroutineDispatcher = Dispatchers.Default,
) : VoiceEngineLoader {

    override suspend fun load(onProgress: (Float?) -> Unit): VoiceEngines {
        // O progresso mede só o que falta: conjuntos já no disco não contam.
        val alreadyPresent = (if (kwsModels.refresh() is KwsModelState.Ready) kwsBytes else 0L) +
            (if (sttModels.refresh() is ModelState.Ready) sttBytes else 0L)
        val (kwsFiles, sttPaths) = coroutineScope {
            val progress = launch {
                combine(kwsModels.state, sttModels.state) { k, s -> downloadProgress(k, s, alreadyPresent) }.collect { p ->
                    if (p != null) onProgress(p)
                }
            }
            try {
                kwsModels.ensureReady() to sttModels.ensureReady()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                throw ModelLoadException("Falha ao baixar os modelos: ${e.message ?: e.javaClass.simpleName}", e)
            } finally {
                progress.cancel()
            }
        }
        onProgress(null)
        return withContext(dispatcher) {
            var wake: WakeWordDetector? = null
            var vad: VoiceActivityDetector? = null
            var recognizer: SpeechRecognizer? = null
            try {
                wake = SherpaKwsWakeWordDetector(kwsFiles, keywordsFile())
                vad = VoiceActivityDetector(SherpaSileroVadEngine(sttPaths.sileroVad, vadConfig), vadConfig.windowSize)
                recognizer = SherpaWhisperRecognizer(sttPaths.whisper)
                VoiceEngines(wake, vad, recognizer)
            } catch (e: Throwable) {
                // Inclui UnsatisfiedLinkError (lib nativa) — não pode derrubar o app.
                runCatching { wake?.close() }
                runCatching { vad?.close() }
                runCatching { recognizer?.close() }
                if (e is CancellationException) throw e
                throw ModelLoadException("Falha ao carregar os modelos: ${e.message ?: e.javaClass.simpleName}", e)
            }
        }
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
    override fun acquire(onLost: () -> Unit) {
        if (request != null || audioManager == null) return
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
        runCatching { audioManager.requestAudioFocus(req) }
        request = req
    }

    @Synchronized
    override fun release() {
        val req = request ?: return
        request = null
        runCatching { audioManager?.abandonAudioFocusRequest(req) }
    }
}

/** Bipe curto (120 ms, abaixo do `minSpeechDuration` do VAD) depois da wake word. */
class ToneWakeCue : WakeCue {
    private val tone: ToneGenerator? by lazy {
        runCatching { ToneGenerator(AudioManager.STREAM_MUSIC, 60) }.getOrNull()
    }

    override fun play() {
        runCatching { tone?.startTone(ToneGenerator.TONE_PROP_BEEP, 120) }
    }
}
