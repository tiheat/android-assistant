package com.tiago.androidassistant

import com.tiago.androidassistant.audio.tts.SpeechSynthesizer
import com.tiago.androidassistant.core.AssistantConfig
import com.tiago.androidassistant.core.AssistantController
import com.tiago.androidassistant.core.AudioCues
import com.tiago.androidassistant.core.DeviceLock
import com.tiago.androidassistant.core.Microphone
import com.tiago.androidassistant.data.AppSettings
import com.tiago.androidassistant.llm.ChatClient
import com.tiago.androidassistant.llm.ModelCatalogClient

/**
 * Release: sem pontos de injeção. Mesmo contrato de leitura do `TestHooks` de `src/debug`, mas
 * tudo constante (`null`/`0`), então o [AppContainer] sempre monta as implementações reais.
 */
object TestHooks {
    val microphone: Microphone? = null
    val chatClient: ChatClient? = null
    val synthesizer: SpeechSynthesizer? = null
    val settings: (suspend () -> AppSettings)? = null
    val deviceLock: DeviceLock? = null
    val assistantConfig: AssistantConfig? = null
    val cues: AudioCues? = null
    val controller: AssistantController? = null
    val modelCatalog: ModelCatalogClient? = null
    const val generation: Int = 0
}
