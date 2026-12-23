package com.tiago.androidassistant

import android.content.Context
import android.util.Log
import com.tiago.androidassistant.audio.AudioCapture
import com.tiago.androidassistant.audio.stt.ModelStore
import com.tiago.androidassistant.audio.tts.AndroidTtsSynthesizer
import com.tiago.androidassistant.audio.tts.SpeechSynthesizer
import com.tiago.androidassistant.audio.wake.KwsModelStore
import com.tiago.androidassistant.audio.wake.OwwConfig
import com.tiago.androidassistant.audio.wake.OwwModelStore
import com.tiago.androidassistant.audio.wake.WakeKeywords
import com.tiago.androidassistant.core.AndroidAudioFocus
import com.tiago.androidassistant.core.AndroidNetworkStatus
import com.tiago.androidassistant.core.AssistantController
import com.tiago.androidassistant.core.AudioCaptureMicrophone
import com.tiago.androidassistant.core.SherpaVoiceEngineLoader
import com.tiago.androidassistant.core.WakeDiagConfig
import com.tiago.androidassistant.core.WakeEngine
import com.tiago.androidassistant.core.AndroidCpuWakeLock
import com.tiago.androidassistant.core.ToneAudioCues
import com.tiago.androidassistant.voice.SystemAssistantSurface
import com.tiago.androidassistant.data.AndroidKeystoreSecretStore
import com.tiago.androidassistant.data.SecretStore
import com.tiago.androidassistant.data.SettingsRepository
import com.tiago.androidassistant.data.settingsDataStore
import com.tiago.androidassistant.llm.ChatClient
import com.tiago.androidassistant.llm.OpenAiChatClient
import com.tiago.androidassistant.net.CleartextPolicy
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import android.content.pm.ApplicationInfo
import com.tiago.androidassistant.core.AudioDiagnostics
import com.tiago.androidassistant.core.LevelDiagnostics
import com.tiago.androidassistant.core.NetworkStatus
import com.tiago.androidassistant.core.writeWav16
import java.io.File
import java.util.concurrent.Executors

/**
 * DI manual: um único container por processo do app. Guarda só o
 * `applicationContext`; nada abaixo recebe Activity/Service.
 */
class AppContainer(context: Context) {
    private val appContext = context.applicationContext

    private val secretStore: SecretStore by lazy { AndroidKeystoreSecretStore() }

    private val debuggable: Boolean
        get() = appContext.applicationInfo.flags and ApplicationInfo.FLAG_DEBUGGABLE != 0

    /**
     * Release só fala HTTPS (manifest `usesCleartextTraffic=false` + validação/cliente);
     * debug permite `http://` para LiteLLM local via `src/debug/AndroidManifest.xml`.
     */
    val cleartextPolicy: CleartextPolicy
        get() = if (debuggable) CleartextPolicy.AllowCleartext else CleartextPolicy.HttpsOnly

    val settingsRepository: SettingsRepository by lazy {
        SettingsRepository(
            appContext.settingsDataStore,
            secretStore,
            cleartextPolicy = cleartextPolicy,
        )
    }

    val chatClient: ChatClient by lazy {
        OpenAiChatClient(cleartextPolicy = cleartextPolicy)
    }

    /** Rede ativa medida (4G/5G/hotspot) para adiar download automático de ~108 MB. */
    val networkStatus: NetworkStatus by lazy { AndroidNetworkStatus(appContext) }

    val modelStore: ModelStore by lazy { ModelStore.create(appContext) }

    /** KWS sherpa-onnx: motor alternativo ([WakeEngine.SHERPA_KWS]); não é baixado com o padrão. */
    val kwsModelStore: KwsModelStore by lazy { KwsModelStore.create(appContext) }

    /** openWakeWord "Hey Jarvis" (motor padrão; modelo CC BY-NC-SA 4.0 baixado em runtime). */
    val owwModelStore: OwwModelStore by lazy { OwwModelStore.create(appContext) }

    private val diagDir: File get() = File(appContext.filesDir, "diag")

    /** Calibração no aparelho (`files/diag/wake.conf`), só em build debuggable. */
    private fun wakeDiagConfig(): WakeDiagConfig {
        if (!debuggable) return WakeDiagConfig()
        val file = File(diagDir, "wake.conf")
        return runCatching { if (file.isFile) WakeDiagConfig.parse(file.readText()) else WakeDiagConfig() }
            .getOrDefault(WakeDiagConfig())
    }

    private val audioDiagnostics: AudioDiagnostics by lazy { audioDiagnostics() }

    val speechSynthesizer: SpeechSynthesizer by lazy { AndroidTtsSynthesizer(appContext) }

    @OptIn(ExperimentalCoroutinesApi::class)
    val assistantController: AssistantController by lazy {
        AssistantController(
            // Uma thread por vez: serializa o estado e tira KWS/VAD da main thread.
            scope = CoroutineScope(SupervisorJob() + Dispatchers.Default.limitedParallelism(1)),
            engineLoader = SherpaVoiceEngineLoader(
                sttModels = modelStore,
                kwsModels = kwsModelStore,
                keywordsFile = { WakeKeywords.materialize(appContext) },
                owwModels = owwModelStore,
                wakeEngine = WakeEngine.OPEN_WAKE_WORD,
                owwConfig = { wakeDiagConfig().threshold?.let { OwwConfig(threshold = it) } ?: OwwConfig() },
                onWakeScore = audioDiagnostics.takeIf { it !== AudioDiagnostics.None }?.let { d -> d::onWakeScore },
                networkStatus = networkStatus,
                log = { Log.i(TAG, it) },
            ),
            microphone = AudioCaptureMicrophone(AudioCapture.create(appContext)),
            chatClient = chatClient,
            synthesizer = speechSynthesizer,
            settings = { settingsRepository.read() },
            audioFocus = AndroidAudioFocus(appContext),
            cues = ToneAudioCues(),
            wakeLock = AndroidCpuWakeLock(appContext),
            log = { message, error -> Log.i(TAG, message, error) },
            logLlmDiagnostics = debuggable,
            diagnostics = audioDiagnostics,
            surface = SystemAssistantSurface(appContext),
        )
    }

    /**
     * Só em build debuggable: nível do áudio e score da wake word no logcat (`Assistant: KWS diag`)
     * e os últimos 30 s em `files/diag/kws_last.wav` (sobrescrito a cada 30 s; armazenamento
     * privado do app). Com `collect=1` em `files/diag/wake.conf`, cada janela de 30 s também
     * fica em `files/diag/collect/` para calibrar o limiar. Release: nada.
     */
    private fun audioDiagnostics(): AudioDiagnostics {
        if (!debuggable) return AudioDiagnostics.None
        val writer = Executors.newSingleThreadExecutor { Thread(it, "AudioDiag").apply { isDaemon = true } }
        return LevelDiagnostics(
            log = { Log.i(TAG, it) },
            dump = { samples -> writer.execute { runCatching { dumpAudio(samples) } } },
        )
    }

    private fun dumpAudio(samples: FloatArray) {
        writeWav16(File(diagDir, "kws_last.wav"), samples)
        val config = wakeDiagConfig()
        if (!config.collect) return
        val dir = File(diagDir, "collect")
        writeWav16(File(dir, "kws_${System.currentTimeMillis()}.wav"), samples)
        dir.listFiles { f -> f.name.endsWith(".wav") }
            ?.sortedByDescending { it.name }
            ?.drop(config.maxCollectFiles)
            ?.forEach { it.delete() }
    }

    companion object {
        private const val TAG = "Assistant"

        @Volatile
        private var instance: AppContainer? = null

        fun get(context: Context): AppContainer =
            instance ?: synchronized(this) {
                instance ?: AppContainer(context.applicationContext).also { instance = it }
            }
    }
}
