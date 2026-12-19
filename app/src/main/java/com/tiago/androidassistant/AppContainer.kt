package com.tiago.androidassistant

import android.content.Context
import com.tiago.androidassistant.data.AndroidKeystoreSecretStore
import com.tiago.androidassistant.data.SecretStore
import com.tiago.androidassistant.data.SettingsRepository
import com.tiago.androidassistant.data.settingsDataStore
import com.tiago.androidassistant.llm.ChatClient
import com.tiago.androidassistant.llm.OpenAiChatClient
import kotlinx.coroutines.flow.first

/** DI manual: um único container por processo do app. */
class AppContainer(context: Context) {
    private val appContext = context.applicationContext

    private val secretStore: SecretStore by lazy { AndroidKeystoreSecretStore() }

    val settingsRepository: SettingsRepository by lazy {
        SettingsRepository(appContext.settingsDataStore, secretStore)
    }

    val chatClient: ChatClient by lazy { OpenAiChatClient() }

    companion object {
        @Volatile
        private var instance: AppContainer? = null

        fun get(context: Context): AppContainer =
            instance ?: synchronized(this) {
                instance ?: AppContainer(context.applicationContext).also { instance = it }
            }
    }
}
