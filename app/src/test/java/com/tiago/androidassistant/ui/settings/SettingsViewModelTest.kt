package com.tiago.androidassistant.ui.settings

import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.ViewModelStore
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import com.tiago.androidassistant.R
import com.tiago.androidassistant.agent.AgentMode
import com.tiago.androidassistant.audio.stt.TranscriptionConfig
import com.tiago.androidassistant.audio.tts.RemoteTtsConfig
import com.tiago.androidassistant.data.AgentProfileSettings
import com.tiago.androidassistant.data.AgentSettings
import com.tiago.androidassistant.data.AppSettings
import com.tiago.androidassistant.data.ListeningMode
import com.tiago.androidassistant.data.SettingsFieldError
import com.tiago.androidassistant.data.SttMode
import com.tiago.androidassistant.data.TtsEngine
import com.tiago.androidassistant.data.VoiceSettings
import com.tiago.androidassistant.llm.LlmConfig
import com.tiago.androidassistant.llm.LlmException
import com.tiago.androidassistant.llm.ModelCatalogResult
import com.tiago.androidassistant.llm.ModelCategory
import com.tiago.androidassistant.llm.ServerModel
import com.tiago.androidassistant.net.CleartextPolicy
import com.tiago.androidassistant.ui.designsystem.LumeFeedbackKind
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/**
 * Rascunho e ações de Configurações no ViewModel (ADR 0032, ADR 0033): lido do repositório uma vez
 * só, salvar por página, área de resultado, seletor de modelos e modo de escuta, com backend fake.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class SettingsViewModelTest {

    private val saved = AppSettings(
        baseUrl = "https://llm.exemplo.com/v1",
        model = "gpt-salvo",
        systemPrompt = "seja breve",
        apiKey = "sk-segredo-salvo",
        sttMode = SttMode.LITELLM,
        sttModel = "whisper-1",
    )

    @Before
    fun setUp() = Dispatchers.setMain(UnconfinedTestDispatcher())

    @After
    fun tearDown() = Dispatchers.resetMain()

    /** Textos: "id|args" para os testes conferirem a mensagem sem depender do idioma. */
    private val strings = SettingsStrings { id, args -> if (args.isEmpty()) "$id" else "$id|${args.joinToString(",")}" }

    private fun text(id: Int) = "$id"

    private class FakeBackend(var settings: AppSettings) : SettingsBackend {
        var reads = 0
        var previewStops = 0
        var savedConnection: Triple<String, String, String>? = null
        var savedKey: String? = null
        var savedVoice: VoiceSettings? = null
        var savedStt: Pair<SttMode, String>? = null
        var savedAgent: AgentSettings? = null
        var chatResult: suspend (LlmConfig) -> String? = { "ok" }
        var chatConfigs = mutableListOf<LlmConfig>()
        var transcribe: suspend (TranscriptionConfig) -> Unit = {}
        var models: suspend (LlmConfig) -> ModelCatalogResult = { ModelCatalogResult(emptyList(), true) }
        var modelConfigs = mutableListOf<LlmConfig>()
        var lanNeeded = false
        var lanGranted = true
        val mode = MutableStateFlow(ListeningMode.OFF)
        val active = MutableStateFlow(false)
        var starts = 0
        var stops = 0
        var clock = 1_000L

        override val cleartextPolicy = CleartextPolicy.HttpsOnly
        override suspend fun read(): AppSettings {
            reads++
            return settings
        }
        override suspend fun saveConnection(baseUrl: String, model: String, systemPrompt: String, apiKey: String?) {
            savedConnection = Triple(baseUrl, model, systemPrompt)
            savedKey = apiKey
            settings = settings.copy(baseUrl = baseUrl, model = model, systemPrompt = systemPrompt, apiKey = apiKey ?: settings.apiKey)
        }
        override suspend fun clearApiKey() {
            settings = settings.copy(apiKey = "")
        }
        override suspend fun saveVoice(voice: VoiceSettings) {
            savedVoice = voice
        }
        override suspend fun saveTranscription(mode: SttMode, model: String) {
            savedStt = mode to model
            settings = settings.copy(sttMode = mode, sttModel = model)
        }
        override suspend fun saveAgent(settings: AgentSettings, lockedApiKey: String?, unlockedApiKey: String?) {
            savedAgent = settings
            this.settings = this.settings.copy(agent = settings)
        }
        override suspend fun clearAgentProfileKey(locked: Boolean) = Unit
        override suspend fun testChat(config: LlmConfig): String? {
            chatConfigs += config
            clock += 250
            return chatResult(config)
        }
        override suspend fun testTranscription(config: TranscriptionConfig) = transcribe(config)
        override suspend fun previewVoice(config: RemoteTtsConfig, text: String) = Unit
        override fun stopVoicePreview() {
            previewStops++
        }
        override suspend fun listModels(config: LlmConfig): ModelCatalogResult {
            modelConfigs += config
            return models(config)
        }
        override suspend fun needsLocalNetwork(baseUrl: String) = lanNeeded
        override fun localNetworkGranted() = lanGranted
        override val listeningMode = mode
        override val sessionActive = active
        override suspend fun setListeningMode(mode: ListeningMode) {
            this.mode.value = mode
        }
        override fun startListening(): String? {
            starts++
            active.value = true
            return null
        }
        override fun stopListening() {
            stops++
            active.value = false
        }
        override fun now(): Long = clock
    }

    private fun viewModel(backend: FakeBackend, page: SettingsPage = SettingsPage.HUB) = SettingsViewModel(backend, strings, page)

    // ---------------------------------------------------------------------------------------
    // Rascunho (ADR 0032)
    // ---------------------------------------------------------------------------------------

    @Test
    fun `carrega o que esta salvo uma vez so`() {
        val backend = FakeBackend(saved)
        val vm = viewModel(backend)
        assertTrue(vm.form.loaded)
        assertEquals("https://llm.exemplo.com/v1", vm.form.baseUrl)
        assertEquals("gpt-salvo", vm.form.model)
        assertEquals("seja breve", vm.form.systemPrompt)
        assertEquals(SttMode.LITELLM, vm.form.sttMode)
        assertEquals("whisper-1", vm.form.sttModel)
        assertEquals(1, backend.reads)
        assertTrue("nada sujo ao abrir", vm.form.dirtyPages.isEmpty())
    }

    @Test
    fun `rascunho editado nao e sobrescrito por nova leitura`() {
        val vm = viewModel(FakeBackend(saved))
        vm.form.baseUrl = "https://outro.exemplo.com/v1"
        vm.form.apiKeyInput = "chave-digitada"
        vm.form.agentForm = vm.form.agentForm.copy(separateProfiles = true, lockedModel = "bloqueado-x")
        vm.form.load(saved, CleartextPolicy.HttpsOnly)
        assertEquals("https://outro.exemplo.com/v1", vm.form.baseUrl)
        assertEquals("chave-digitada", vm.form.apiKeyInput)
        assertTrue(vm.form.agentForm.separateProfiles)
        assertEquals("bloqueado-x", vm.form.agentForm.lockedModel)
    }

    @Test
    fun `instalacao nova sugere o alias padrao e nao marca url vazia como erro nem como nao salvo`() {
        val vm = viewModel(FakeBackend(AppSettings()))
        assertEquals(AgentSettings.DEFAULT_UNLOCKED_MODEL, vm.form.model)
        assertNull(vm.form.baseUrlError)
        assertFalse(vm.form.connectionDirty)
    }

    @Test
    fun `url http salva aparece com erro ja ao abrir em release`() {
        val vm = viewModel(FakeBackend(saved.copy(baseUrl = "http://192.168.0.2:4000")))
        assertEquals(SettingsFieldError.CLEARTEXT_NOT_ALLOWED, vm.form.baseUrlError)
    }

    @Test
    fun `nao salvo por pagina e descartar volta ao que esta gravado`() {
        val vm = viewModel(FakeBackend(saved))
        vm.form.voice = vm.form.voice.copy(engine = TtsEngine.LITELLM)
        vm.form.agentForm = vm.form.agentForm.copy(webSearch = false)
        assertEquals(listOf(SettingsPage.VOICE, SettingsPage.AGENT), vm.form.dirtyPages)
        assertTrue("Perfis usa o rascunho do Agente", vm.form.isDirty(SettingsPage.PROFILES))
        assertFalse(vm.form.isDirty(SettingsPage.CONNECTION))
        vm.form.apiKeyInput = "nova"
        assertTrue("chave digitada conta como mudança", vm.form.connectionDirty)
        vm.form.discard()
        assertTrue(vm.form.dirtyPages.isEmpty())
        assertEquals(TtsEngine.ANDROID, vm.form.voice.engine)
        assertEquals("", vm.form.apiKeyInput)
    }

    @Test
    fun `acao em curso segue no escopo do ViewModel e para a previa ao sair`() {
        val backend = FakeBackend(saved)
        val store = ViewModelStore()
        val vm = ViewModelProvider.create(store, viewModelFactory { initializer { viewModel(backend) } })[SettingsViewModel::class]
        val started = CompletableDeferred<Unit>()
        vm.form.previewJob = vm.scope.launch {
            started.complete(Unit)
            awaitCancellation()
        }
        assertTrue(started.isCompleted)
        store.clear()
        assertTrue(vm.form.previewJob!!.isCancelled)
        assertEquals(1, backend.previewStops)
    }

    // ---------------------------------------------------------------------------------------
    // Navegação e saída com rascunho
    // ---------------------------------------------------------------------------------------

    @Test
    fun `voltar sobe um nivel e no hub fecha`() {
        val vm = viewModel(FakeBackend(saved), SettingsPage.PROFILES)
        assertFalse(vm.back(wide = false))
        assertEquals(SettingsPage.AGENT, vm.page)
        assertFalse(vm.back(wide = false))
        assertEquals(SettingsPage.HUB, vm.page)
        assertTrue(vm.back(wide = false))
    }

    @Test
    fun `em duas colunas a pagina de primeiro nivel fecha direto, perfis volta ao agente`() {
        val vm = viewModel(FakeBackend(saved), SettingsPage.PROFILES)
        assertFalse(vm.back(wide = true))
        assertEquals(SettingsPage.AGENT, vm.page)
        assertTrue(vm.back(wide = true))
    }

    @Test
    fun `sair com rascunho pede confirmacao e salvar tudo grava cada pagina`() {
        val backend = FakeBackend(saved)
        val vm = viewModel(backend)
        vm.form.voice = vm.form.voice.copy(engine = TtsEngine.LITELLM)
        vm.form.systemPrompt = "outro prompt"
        assertFalse(vm.back(wide = false))
        assertTrue(vm.confirmExit)
        var exited = false
        vm.saveAll { exited = true }
        assertTrue(exited)
        assertFalse(vm.confirmExit)
        assertEquals("outro prompt", backend.savedConnection?.third)
        assertEquals(TtsEngine.LITELLM, backend.savedVoice?.engine)
        assertTrue(vm.form.dirtyPages.isEmpty())
    }

    @Test
    fun `salvar tudo com erro de validacao fica na pagina com o erro`() {
        val vm = viewModel(FakeBackend(saved))
        vm.form.baseUrl = "http://inseguro.lan"
        var exited = false
        vm.saveAll { exited = true }
        assertFalse(exited)
        assertEquals(SettingsPage.CONNECTION, vm.page)
        assertEquals(text(R.string.settings_result_fix_url_https), vm.feedback[SettingsPage.CONNECTION]?.summary)
    }

    // ---------------------------------------------------------------------------------------
    // Conexão: salvar, testar, área de resultado (§5.1)
    // ---------------------------------------------------------------------------------------

    @Test
    fun `salvar conexao grava, limpa a chave digitada e mostra a mensagem curta`() {
        val backend = FakeBackend(saved)
        val vm = viewModel(backend)
        vm.form.model = "novo"
        vm.form.apiKeyInput = "sk-nova"
        vm.saveConnection()
        assertEquals("novo", backend.savedConnection?.second)
        assertEquals("sk-nova", backend.savedKey)
        assertEquals("", vm.form.apiKeyInput)
        val fb = vm.feedback[SettingsPage.CONNECTION]
        assertEquals(LumeFeedbackKind.SUCCESS, fb?.kind)
        assertEquals(text(R.string.settings_result_connection_saved), fb?.summary)
        assertFalse(vm.form.connectionDirty)
    }

    @Test
    fun `validacao fica no campo e no resumo e nao grava`() {
        val backend = FakeBackend(saved)
        val vm = viewModel(backend)
        vm.form.model = " "
        vm.saveConnection()
        assertNull(backend.savedConnection)
        assertEquals(SettingsFieldError.REQUIRED, vm.form.modelError)
        assertEquals(text(R.string.settings_result_fix_model), vm.feedback[SettingsPage.CONNECTION]?.summary)
    }

    @Test
    fun `testar conexao ok usa a chave salva, mostra detalhes sem a chave e atualiza a lista de modelos`() {
        val backend = FakeBackend(saved)
        val vm = viewModel(backend)
        vm.testConnection()
        assertEquals("sk-segredo-salvo", backend.chatConfigs.single().apiKey)
        val fb = checkNotNull(vm.feedback[SettingsPage.CONNECTION])
        assertEquals(text(R.string.settings_result_test_ok), fb.summary)
        val details = checkNotNull(fb.details)
        assertFalse("nunca a chave", details.contains("sk-segredo-salvo"))
        assertTrue(details.contains("llm.exemplo.com/v1/chat/completions"))
        assertTrue(details.contains("gpt-salvo"))
        assertTrue(details.contains(text(R.string.settings_detail_key_draft)))
        assertTrue("duração", details.contains("${R.string.settings_detail_duration_value}|250"))
        assertEquals("lista de modelos em segundo plano", 1, backend.modelConfigs.size)
        assertNotNull(vm.fieldModels[ModelField.CONNECTION])
    }

    @Test
    fun `testar conexao sem texto tem mensagem propria`() {
        val backend = FakeBackend(saved).apply { chatResult = { null } }
        val vm = viewModel(backend)
        vm.testConnection()
        assertEquals(text(R.string.settings_result_test_empty), vm.feedback[SettingsPage.CONNECTION]?.summary)
    }

    @Test
    fun `erro 401 vira resumo curto e detalhes tecnicos sem corpo HTTP`() {
        val backend = FakeBackend(saved).apply { chatResult = { throw LlmException.Http(401, """{"error":"sk-vazou"}""") } }
        val vm = viewModel(backend)
        vm.testConnection()
        val fb = checkNotNull(vm.feedback[SettingsPage.CONNECTION])
        assertEquals(LumeFeedbackKind.ERROR, fb.kind)
        assertEquals(text(R.string.settings_result_key_refused), fb.summary)
        val details = checkNotNull(fb.details)
        assertTrue(details.contains("LlmException.Http"))
        assertTrue(details.contains("401"))
        assertFalse("sem corpo HTTP", details.contains("sk-vazou"))
        assertFalse(details.contains("sk-segredo-salvo"))
        assertEquals("falha não busca modelos", 0, backend.modelConfigs.size)
    }

    @Test
    fun `rede local negada pede a permissao antes e depois mostra Abrir ajustes`() {
        val backend = FakeBackend(saved).apply {
            lanNeeded = true
            lanGranted = false
            chatResult = { throw LlmException.Network(java.io.IOException("x")) }
        }
        val vm = viewModel(backend)
        vm.testConnection()
        assertTrue(vm.form.localNetworkRequested)
        assertTrue(vm.form.retestAfterLocalNetwork)
        assertTrue(backend.chatConfigs.isEmpty())
        vm.testConnection(permissionAsked = true)
        val fb = checkNotNull(vm.feedback[SettingsPage.CONNECTION])
        assertEquals(text(R.string.settings_result_local_network), fb.summary)
        assertEquals(text(R.string.settings_result_open_settings), fb.actionLabel)
    }

    @Test
    fun `edicao na pagina some com a mensagem anterior`() {
        val vm = viewModel(FakeBackend(saved))
        vm.saveConnection()
        assertNotNull(vm.feedback[SettingsPage.CONNECTION])
        vm.edited(SettingsPage.CONNECTION)
        assertNull(vm.feedback[SettingsPage.CONNECTION])
    }

    // ---------------------------------------------------------------------------------------
    // Voz: um Salvar para voz e transcrição (Q3)
    // ---------------------------------------------------------------------------------------

    @Test
    fun `salvar voz grava voz e transcricao juntas`() {
        val backend = FakeBackend(saved)
        val vm = viewModel(backend)
        vm.form.voice = VoiceSettings(engine = TtsEngine.LITELLM, model = "tts-x")
        vm.form.sttModel = "stt-x"
        vm.saveVoice()
        assertEquals("tts-x", backend.savedVoice?.model)
        assertEquals(SttMode.LITELLM to "stt-x", backend.savedStt)
        assertEquals(text(R.string.settings_result_voice_saved), vm.feedback[SettingsPage.VOICE]?.summary)
        assertFalse(vm.form.voiceDirty)
    }

    @Test
    fun `testar transcricao 404 tem a mensagem do modelo de transcricao`() {
        val backend = FakeBackend(saved).apply { transcribe = { throw LlmException.Http(404, "") } }
        val vm = viewModel(backend)
        vm.testTranscription()
        assertEquals(text(R.string.settings_result_stt_not_found), vm.feedback[SettingsPage.VOICE]?.summary)
    }

    @Test
    fun `testar transcricao sem conexao valida aponta para a Conexao`() {
        val vm = viewModel(FakeBackend(saved.copy(baseUrl = "")))
        vm.testTranscription()
        val fb = checkNotNull(vm.feedback[SettingsPage.VOICE])
        assertEquals(text(R.string.settings_result_stt_needs_connection), fb.summary)
        assertEquals(text(R.string.settings_open_connection), fb.actionLabel)
    }

    // ---------------------------------------------------------------------------------------
    // Seletor de modelos (§5.2)
    // ---------------------------------------------------------------------------------------

    private val catalog = ModelCatalogResult(
        listOf(ServerModel("medio", ModelCategory.CHAT), ServerModel("tts-1", ModelCategory.TTS)),
        typed = true,
    )

    @Test
    fun `abrir o seletor busca com a URL e a chave do rascunho`() {
        val backend = FakeBackend(saved).apply { models = { catalog } }
        val vm = viewModel(backend)
        vm.form.apiKeyInput = "sk-digitada"
        vm.openPicker(ModelField.TTS)
        val picker = checkNotNull(vm.picker)
        assertEquals(catalog, picker.result)
        assertFalse(picker.loading)
        assertEquals("llm.exemplo.com", picker.host)
        assertEquals("sk-digitada", backend.modelConfigs.single().apiKey)
        assertEquals("https://llm.exemplo.com/v1", backend.modelConfigs.single().baseUrl)
    }

    @Test
    fun `perfil busca com a chave do proprio perfil`() {
        val agent = AgentSettings(separateProfiles = true, lockedProfile = AgentProfileSettings("leve", apiKey = "sk-perfil"))
        val backend = FakeBackend(saved.copy(agent = agent)).apply { models = { catalog } }
        val vm = viewModel(backend)
        vm.openPicker(ModelField.PROFILE_LOCKED)
        assertEquals("sk-perfil", backend.modelConfigs.single().apiKey)
        vm.closePicker()
        vm.openPicker(ModelField.PROFILE_UNLOCKED)
        assertEquals("perfil sem chave usa a da Conexão", "sk-segredo-salvo", backend.modelConfigs.last().apiKey)
    }

    @Test
    fun `cache aparece na hora e a lista e buscada de novo a cada abertura`() {
        val pending = CompletableDeferred<ModelCatalogResult>()
        var calls = 0
        val backend = FakeBackend(saved).apply {
            models = {
                calls++
                if (calls == 1) catalog else pending.await()
            }
        }
        val vm = viewModel(backend)
        vm.openPicker(ModelField.CONNECTION)
        vm.closePicker()
        vm.openPicker(ModelField.CONNECTION)
        assertEquals(2, calls)
        assertEquals("cache enquanto busca", catalog, vm.picker?.result)
        assertFalse(vm.picker!!.loading)
    }

    @Test
    fun `erro ao listar mostra a mensagem dentro do seletor e nao muda o valor`() {
        val backend = FakeBackend(saved).apply { models = { throw LlmException.Timeout() } }
        val vm = viewModel(backend)
        vm.openPicker(ModelField.CONNECTION)
        val error = checkNotNull(vm.picker?.error)
        assertEquals(text(R.string.settings_result_models_failed), error.summary)
        assertTrue(checkNotNull(error.details).contains("llm.exemplo.com/v1/models"))
        assertEquals("gpt-salvo", vm.form.model)
        backend.models = { catalog }
        vm.retryPicker()
        assertNull(vm.picker?.error)
        assertEquals(catalog, vm.picker?.result)
    }

    @Test
    fun `sem URL valida o seletor pede a Conexao e nao busca`() {
        val backend = FakeBackend(saved.copy(baseUrl = ""))
        val vm = viewModel(backend)
        vm.openPicker(ModelField.CONNECTION)
        assertTrue(checkNotNull(vm.picker).needsConnection)
        assertTrue(backend.modelConfigs.isEmpty())
    }

    @Test
    fun `escolher entra no rascunho da pagina do campo e fecha`() {
        val backend = FakeBackend(saved).apply { models = { catalog } }
        val vm = viewModel(backend)
        vm.openPicker(ModelField.TTS)
        vm.chooseModel(ModelField.TTS, "tts-1")
        assertNull(vm.picker)
        assertEquals("tts-1", vm.form.voice.model)
        assertTrue(vm.form.voiceDirty)
        vm.chooseModel(ModelField.LOCKED, "leve")
        assertEquals("leve", vm.form.agentForm.lockedModel)
        vm.chooseModel(ModelField.PROFILE_UNLOCKED, "medio")
        assertEquals("medio", vm.form.agentForm.unlockedProfile.model)
        vm.chooseModel(ModelField.STT, "")
        assertEquals("padrão = vazio", "", vm.form.sttModel)
    }

    // ---------------------------------------------------------------------------------------
    // Escuta (issue #95)
    // ---------------------------------------------------------------------------------------

    @Test
    fun `ligar com o app aberto grava o modo e inicia a escuta`() {
        val backend = FakeBackend(saved)
        val vm = viewModel(backend)
        vm.applyListeningMode(ListeningMode.APP_OPEN, micGranted = true)
        assertEquals(ListeningMode.APP_OPEN, backend.mode.value)
        assertEquals(1, backend.starts)
        assertEquals(ListeningMode.APP_OPEN, vm.listeningMode.value)
    }

    @Test
    fun `trocar entre modos ligados com a escuta rodando nao reinicia`() {
        val backend = FakeBackend(saved).apply { active.value = true; mode.value = ListeningMode.APP_OPEN }
        val vm = viewModel(backend)
        vm.applyListeningMode(ListeningMode.ALWAYS, micGranted = true)
        assertEquals(ListeningMode.ALWAYS, backend.mode.value)
        assertEquals(0, backend.starts)
    }

    @Test
    fun `sem microfone o modo nao muda e aparece o erro com Abrir ajustes`() {
        val backend = FakeBackend(saved)
        val vm = viewModel(backend)
        vm.applyListeningMode(ListeningMode.ALWAYS, micGranted = false)
        assertEquals(ListeningMode.OFF, backend.mode.value)
        assertEquals(0, backend.starts)
        val fb = checkNotNull(vm.feedback[SettingsPage.SYSTEM])
        assertEquals(text(R.string.settings_result_mic_denied), fb.summary)
        assertEquals(text(R.string.settings_result_open_settings), fb.actionLabel)
    }

    @Test
    fun `desligada para a escuta`() {
        val backend = FakeBackend(saved).apply { active.value = true; mode.value = ListeningMode.ALWAYS }
        val vm = viewModel(backend)
        vm.applyListeningMode(ListeningMode.OFF, micGranted = true)
        assertEquals(ListeningMode.OFF, backend.mode.value)
        assertEquals(1, backend.stops)
        assertFalse(vm.sessionActive.value)
    }

    @Test
    fun `parar escuta agora vira Desligada e mostra Escuta parada`() {
        val backend = FakeBackend(saved).apply { active.value = true; mode.value = ListeningMode.ALWAYS }
        val vm = viewModel(backend)
        assertTrue(vm.sessionActive.value)
        vm.stopListeningNow()
        assertEquals(ListeningMode.OFF, backend.mode.value)
        assertEquals(1, backend.stops)
        assertEquals(text(R.string.settings_result_listening_stopped), vm.feedback[SettingsPage.SYSTEM]?.summary)
    }

    @Test
    fun `remover chave do perfil mostra a mensagem do perfil`() {
        val vm = viewModel(FakeBackend(saved))
        vm.removeAgentProfileKey(AgentMode.UNLOCKED)
        assertEquals(text(R.string.settings_result_profile_key_removed_unlocked), vm.feedback[SettingsPage.AGENT]?.summary)
    }
}
