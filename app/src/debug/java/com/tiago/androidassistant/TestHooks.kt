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
 * Pontos de injeção dos testes e2e (instrumentados), **só no build debug**. O build release tem
 * um `TestHooks` homônimo em `src/release` com tudo `null`/constante, então nada disto existe
 * no APK de release.
 *
 * O [AppContainer] consulta estes campos ao montar o [AssistantController] (serviço, painel e
 * tela principal usam o mesmo): microfone (WAV), LLM, TTS, configurações, bloqueio e prazos
 * podem ser trocados sem mexer no código de produção. Depois de mudar qualquer campo, chame
 * [rebuild] (ou use [install]) para o próximo acesso a `assistantController` montar um
 * controlador novo; quem já tem a referência antiga (ViewModel, serviço) continua com ela, então
 * instale antes de abrir telas/serviço. [reset] volta tudo ao padrão do app.
 */
object TestHooks {
    /** Substitui o `AudioCapture` (ex.: WAV injetado). */
    @Volatile var microphone: Microphone? = null

    /** Substitui o `OpenAiChatClient` (o servidor fake via MockWebServer dispensa isto: basta [settings]). */
    @Volatile var chatClient: ChatClient? = null

    /** Substitui a voz (Android/LiteLLM) por um TTS fake determinístico. */
    @Volatile var synthesizer: SpeechSynthesizer? = null

    /** Configurações vistas pelo controlador e pelo roteamento de STT (não grava o DataStore do usuário). */
    @Volatile var settings: (suspend () -> AppSettings)? = null

    /** Estado de bloqueio (padrão: `KeyguardDeviceLock` real). */
    @Volatile var deviceLock: DeviceLock? = null

    /** Prazos do controlador (ex.: timeout de resposta curto). */
    @Volatile var assistantConfig: AssistantConfig? = null

    /** Bipes/tons (padrão: `ToneAudioCues`). */
    @Volatile var cues: AudioCues? = null

    /** Lista de modelos do seletor de Configurações (lida a cada uso pelo `AppContainer`). */
    @Volatile var modelCatalog: ModelCatalogClient? = null

    /** Controlador inteiro já montado pelo teste (tem prioridade sobre os campos acima). */
    @Volatile var controller: AssistantController? = null

    /** Muda a cada [rebuild]: o [AppContainer] monta outro controlador no próximo acesso. */
    @Volatile var generation: Int = 0
        private set

    fun rebuild() {
        generation++
    }

    /** Aplica [block] e força um controlador novo. */
    fun install(block: TestHooks.() -> Unit) {
        block()
        rebuild()
    }

    fun reset() {
        microphone = null
        chatClient = null
        synthesizer = null
        settings = null
        deviceLock = null
        assistantConfig = null
        cues = null
        controller = null
        modelCatalog = null
        rebuild()
    }
}
