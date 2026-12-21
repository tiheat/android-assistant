package com.tiago.androidassistant

import android.content.Context
import android.util.Log
import com.tiago.androidassistant.audio.AudioCapture
import com.tiago.androidassistant.audio.stt.ModelStore
import com.tiago.androidassistant.audio.tts.AndroidTtsSynthesizer
import com.tiago.androidassistant.audio.tts.SpeechSynthesizer
import com.tiago.androidassistant.audio.wake.KwsModelStore
import com.tiago.androidassistant.audio.wake.WakeKeywords
import com.tiago.androidassistant.core.AndroidAudioFocus
import com.tiago.androidassistant.core.AssistantController
import com.tiago.androidassistant.core.AudioCaptureMicrophone
import com.tiago.androidassistant.core.SherpaVoiceEngineLoader
import com.tiago.androidassistant.core.AndroidCpuWakeLock
import com.tiago.androidassistant.core.ToneAudioCues
import com.tiago.androidassistant.data.AndroidKeystoreSecretStore
import com.tiago.androidassistant.data.SecretStore
import com.tiago.androidassistant.data.SettingsRepository
import com.tiago.androidassistant.data.settingsDataStore
import com.tiago.androidassistant.llm.ChatClient
import com.tiago.androidassistant.llm.OpenAiChatClient
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob

/**
 * DI manual: um único container por processo do app. Guarda só o
 * `applicationContext`; nada abaixo recebe Activity/Service.
 */
class AppContainer(context: Context) {
    private val appContext = context.applicationContext

    private val secretStore: SecretStore by lazy { AndroidKeystoreSecretStore() }

    val settingsRepository: SettingsRepository by lazy {
        SettingsRepository(appContext.settingsDataStore, secretStore)
    }

    val chatClient: ChatClient by lazy { OpenAiChatClient() }

    val modelStore: ModelStore by lazy { ModelStore.create(appContext) }

    val kwsModelStore: KwsModelStore by lazy { KwsModelStore.create(appContext) }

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
        )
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
