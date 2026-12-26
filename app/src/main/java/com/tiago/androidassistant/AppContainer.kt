package com.tiago.androidassistant

import android.content.Context
import android.content.Intent
import android.util.Log
import com.tiago.androidassistant.audio.AudioCapture
import com.tiago.androidassistant.audio.stt.ModelStore
import com.tiago.androidassistant.audio.tts.AndroidPcmPlayer
import com.tiago.androidassistant.audio.stt.OpenAiTranscriptionClient
import com.tiago.androidassistant.audio.stt.TranscriptionClient
import com.tiago.androidassistant.audio.tts.AndroidTtsSynthesizer
import com.tiago.androidassistant.audio.tts.OpenAiSpeechClient
import com.tiago.androidassistant.audio.tts.PcmPlayer
import com.tiago.androidassistant.audio.tts.RemoteSpeechClient
import com.tiago.androidassistant.audio.tts.RemoteTtsConfig
import com.tiago.androidassistant.audio.tts.RemoteTtsSynthesizer
import com.tiago.androidassistant.audio.tts.remoteTtsLogMessage
import com.tiago.androidassistant.data.awaitFirstSettings
import com.tiago.androidassistant.audio.tts.SpeechSynthesizer
import com.tiago.androidassistant.audio.wake.KwsModelStore
import com.tiago.androidassistant.audio.wake.OwwConfig
import com.tiago.androidassistant.audio.wake.OwwModelStore
import com.tiago.androidassistant.audio.wake.WakeKeywords
import com.tiago.androidassistant.core.AndroidAudioFocus
import com.tiago.androidassistant.core.AndroidNetworkStatus
import com.tiago.androidassistant.core.AssistantConfig
import com.tiago.androidassistant.agent.AgentTools
import com.tiago.androidassistant.agent.LiteLlmAgentTools
import com.tiago.androidassistant.agent.LiteLlmToolClient
import com.tiago.androidassistant.core.AssistantController
import com.tiago.androidassistant.core.AudioCaptureMicrophone
import com.tiago.androidassistant.core.KeyguardDeviceLock
import com.tiago.androidassistant.core.UnlockSource
import com.tiago.androidassistant.core.SherpaVoiceEngineLoader
import com.tiago.androidassistant.core.SttRoutingEngineLoader
import com.tiago.androidassistant.core.WakeDiagConfig
import com.tiago.androidassistant.core.WakeDiagRecorder
import com.tiago.androidassistant.core.WakeEngine
import com.tiago.androidassistant.core.AndroidCpuWakeLock
import com.tiago.androidassistant.core.ToneAudioCues
import com.tiago.androidassistant.voice.SystemAssistantSurface
import com.tiago.androidassistant.data.AndroidKeystoreSecretStore
import com.tiago.androidassistant.data.AppSettings
import com.tiago.androidassistant.data.remoteTtsConfig
import com.tiago.androidassistant.data.SecretStore
import com.tiago.androidassistant.data.SettingsRepository
import com.tiago.androidassistant.data.settingsDataStore
import com.tiago.androidassistant.llm.ChatClient
import com.tiago.androidassistant.llm.OpenAiChatClient
import com.tiago.androidassistant.net.CleartextPolicy
import com.tiago.androidassistant.net.RetryPolicy
import com.tiago.androidassistant.llm.LiteLlmModelCatalogClient
import com.tiago.androidassistant.llm.ModelCatalogClient
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.stateIn
import android.content.pm.ApplicationInfo
import com.tiago.androidassistant.core.AudioDiagnostics
import com.tiago.androidassistant.core.LevelDiagnostics
import com.tiago.androidassistant.core.NetworkStatus
import com.tiago.androidassistant.observability.SentrySetup
import com.tiago.androidassistant.observability.Telemetry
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
        OpenAiChatClient(cleartextPolicy = cleartextPolicy, retryPolicy = RetryPolicy.Chat)
    }

    /** Rede ativa medida (4G/5G/hotspot) para adiar download automático de ~108 MB. */
    val networkStatus: NetworkStatus by lazy { AndroidNetworkStatus(appContext) }

    /** STT remoto (LiteLLM `/v1/audio/transcriptions`), usado quando escolhido nas Configurações. */
    val transcriptionClient: TranscriptionClient by lazy { OpenAiTranscriptionClient(cleartextPolicy = cleartextPolicy) }

    /** Lista de modelos do LiteLLM para o seletor de Configurações (§5.2; nada vai para log). */
    val modelCatalogClient: ModelCatalogClient
        get() = TestHooks.modelCatalog ?: liteLlmModelCatalog

    private val liteLlmModelCatalog by lazy { LiteLlmModelCatalogClient(cleartextPolicy = cleartextPolicy) }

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

    private val wakeDiagRecorder: WakeDiagRecorder by lazy { WakeDiagRecorder(diagDir) }

    /** Escopo do app para estados derivados das configurações (vive com o processo). */
    private val appScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    /**
     * Últimas configurações em memória (`null` até a primeira leitura do DataStore). O TTS lê
     * daqui a cada trecho; antes da primeira leitura ele espera o valor real em vez de usar o
     * padrão (motor Android), para a primeira frase logo após abrir o app respeitar o LiteLLM.
     */
    private val currentSettings: StateFlow<AppSettings?> by lazy {
        settingsRepository.settings
            .catch { e -> Log.w(TAG, "Falha ao ler configurações", e) }
            .stateIn(appScope, SharingStarted.Eagerly, null)
    }

    /** Configuração atual da voz remota; espera a primeira leitura (até [SETTINGS_WAIT_MS]). */
    private suspend fun currentRemoteTtsConfig(): RemoteTtsConfig? =
        awaitFirstSettings(currentSettings, SETTINGS_WAIT_MS)?.remoteTtsConfig(cleartextPolicy)

    val remoteSpeechClient: RemoteSpeechClient by lazy { OpenAiSpeechClient(cleartextPolicy = cleartextPolicy) }

    private val remoteTts: RemoteTtsSynthesizer by lazy {
        RemoteTtsSynthesizer(
            fallback = AndroidTtsSynthesizer(appContext),
            client = remoteSpeechClient,
            player = AndroidPcmPlayer(),
            config = ::currentRemoteTtsConfig,
            scope = appScope,
            log = { message, error -> Log.w(TAG, remoteTtsLogMessage(message, error, includeBody = debuggable), error) },
        )
    }

    /** Voz das respostas: LiteLLM quando escolhido nas Configurações, senão (ou se falhar) a do Android. */
    val speechSynthesizer: SpeechSynthesizer get() = remoteTts

    /** Depois de salvar a voz: a próxima frase volta a tentar o remoto. */
    fun onVoiceSettingsChanged() = remoteTts.resetFallbackCooldown()

    private val previewPlayer: PcmPlayer by lazy { AndroidPcmPlayer() }

    /** Toca uma amostra com a voz remota informada (botão "Ouvir amostra"); lança em erro. */
    suspend fun previewVoice(config: RemoteTtsConfig, text: String) {
        previewPlayer.stop()
        try {
            previewPlayer.play(remoteSpeechClient.synthesize(config, text))
        } finally {
            previewPlayer.stop()
        }
    }

    fun stopVoicePreview() = previewPlayer.stop()

    private var builtController: AssistantController? = null
    private var builtGeneration = 0

    /**
     * Controlador único do processo (serviço, painel e tela principal). Em release é montado uma
     * vez; no debug os testes e2e podem trocar peças por [TestHooks] (src/debug) — a cada
     * `TestHooks.rebuild()` o próximo acesso monta outro (o anterior é parado).
     */
    val assistantController: AssistantController
        get() = TestHooks.controller ?: synchronized(this) {
            val generation = TestHooks.generation
            builtController?.takeIf { builtGeneration == generation }
                ?: buildAssistantController().also { fresh ->
                    builtController?.stop()
                    builtController = fresh
                    builtGeneration = generation
                }
        }

    /** Configurações vistas pelo controlador/STT; no debug um teste pode fixar outras (TestHooks). */
    private suspend fun controllerSettings(): AppSettings =
        TestHooks.settings?.invoke() ?: settingsRepository.read()

    @OptIn(ExperimentalCoroutinesApi::class)
    private fun buildAssistantController(): AssistantController =
        AssistantController(
            // Uma thread por vez: serializa o estado e tira KWS/VAD da main thread.
            scope = CoroutineScope(SupervisorJob() + Dispatchers.Default.limitedParallelism(1)),
            engineLoader = SttRoutingEngineLoader(
                delegate = SherpaVoiceEngineLoader(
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
                settings = ::controllerSettings,
                transcriptionClient = transcriptionClient,
                log = { message, error -> Log.i(TAG, message, error) },
                cleartextPolicy = cleartextPolicy,
            ),
            microphone = TestHooks.microphone ?: AudioCaptureMicrophone(AudioCapture.create(appContext)),
            chatClient = TestHooks.chatClient ?: chatClient,
            synthesizer = TestHooks.synthesizer ?: speechSynthesizer,
            settings = ::controllerSettings,
            audioFocus = AndroidAudioFocus(appContext),
            cues = TestHooks.cues ?: ToneAudioCues(),
            wakeLock = AndroidCpuWakeLock(appContext),
            config = TestHooks.assistantConfig ?: AssistantConfig(),
            log = { message, error -> Log.i(TAG, message, error) },
            logLlmDiagnostics = debuggable,
            diagnostics = audioDiagnostics,
            surface = SystemAssistantSurface(appContext),
            deviceLock = TestHooks.deviceLock ?: keyguardDeviceLock,
            agentTools = agentTools,
            telemetry = telemetry,
        )

    /** Telemetria de produto (ADR 0029): real com o SDK do Sentry ligado (DSN), senão no-op. */
    val telemetry: Telemetry by lazy { SentrySetup.telemetry() }

    /** Ferramentas do agente: MCP e busca web pelo LiteLLM, com a guarda do app (ADR 0024). */
    private val agentTools: AgentTools by lazy {
        LiteLlmAgentTools(
            client = LiteLlmToolClient(cleartextPolicy = cleartextPolicy),
            log = { Log.i(TAG, it) },
        )
    }

    /** Um receptor de tela/desbloqueio por processo, mesmo que o controlador seja remontado. */
    private val keyguardDeviceLock: KeyguardDeviceLock by lazy {
        KeyguardDeviceLock(appContext).also { lock ->
            // Desbloqueio real/tela apagada → pedido pendente (ADR 0026); só o controlador já montado.
            lock.onLockEvent = { action ->
                val controller = TestHooks.controller ?: synchronized(this) { builtController }
                when (action) {
                    Intent.ACTION_USER_PRESENT -> controller?.onDeviceUnlocked(UnlockSource.USER_PRESENT)
                    Intent.ACTION_SCREEN_OFF -> controller?.onScreenOff()
                }
            }
        }
    }

    /**
     * Só em build debuggable: nível do áudio e score da wake word no logcat (`Assistant: KWS diag`).
     * A gravação de áudio em `files/diag/` é **opt-in** (`dump=1` e/ou `collect=1` no
     * `files/diag/wake.conf`); por padrão nenhum WAV é criado ou regravado. Release: nada.
     */
    private fun audioDiagnostics(): AudioDiagnostics {
        if (!debuggable) return AudioDiagnostics.None
        val writer = Executors.newSingleThreadExecutor { Thread(it, "AudioDiag").apply { isDaemon = true } }
        return LevelDiagnostics(
            log = { Log.i(TAG, it) },
            dump = { samples -> writer.execute { runCatching { wakeDiagRecorder.record(samples, wakeDiagConfig()) } } },
        )
    }

    companion object {
        /** Teto da espera pela primeira leitura das configurações antes de falar (cai para o Android). */
        private const val SETTINGS_WAIT_MS = 2_000L

        private const val TAG = "Assistant"

        @Volatile
        private var instance: AppContainer? = null

        fun get(context: Context): AppContainer =
            instance ?: synchronized(this) {
                instance ?: AppContainer(context.applicationContext).also { instance = it }
            }
    }
}
