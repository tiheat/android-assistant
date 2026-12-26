package com.tiago.androidassistant.ui.settings

import com.tiago.androidassistant.data.AgentSettings
import com.tiago.androidassistant.data.AppSettings
import com.tiago.androidassistant.data.SettingsFieldError
import com.tiago.androidassistant.data.SttMode
import com.tiago.androidassistant.net.CleartextPolicy
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.ViewModelStore
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/**
 * Rascunho de Configurações no ViewModel (ADR 0032): lido do repositório uma vez só; o que foi
 * digitado e o andamento das ações não dependem da composição (que morre na rotação).
 */
@OptIn(ExperimentalCoroutinesApi::class)
class SettingsViewModelTest {

    private val saved = AppSettings(
        baseUrl = "https://llm.exemplo.com/v1",
        model = "gpt-salvo",
        systemPrompt = "seja breve",
        sttMode = SttMode.LITELLM,
        sttModel = "whisper-1",
    )

    @Before
    fun setUp() = Dispatchers.setMain(UnconfinedTestDispatcher())

    @After
    fun tearDown() = Dispatchers.resetMain()

    private class Fakes(var reads: Int = 0, var previewStops: Int = 0)

    private fun viewModel(fakes: Fakes, settings: AppSettings = saved) = SettingsViewModel(
        readSettings = {
            fakes.reads++
            settings
        },
        cleartextPolicy = CleartextPolicy.HttpsOnly,
        stopVoicePreview = { fakes.previewStops++ },
    )

    @Test
    fun `carrega o que esta salvo uma vez so`() {
        val fakes = Fakes()
        val vm = viewModel(fakes)
        assertTrue(vm.form.loaded)
        assertEquals("https://llm.exemplo.com/v1", vm.form.baseUrl)
        assertEquals("gpt-salvo", vm.form.model)
        assertEquals("seja breve", vm.form.systemPrompt)
        assertEquals(SttMode.LITELLM, vm.form.sttMode)
        assertEquals("whisper-1", vm.form.sttModel)
        assertEquals(1, fakes.reads)
    }

    @Test
    fun `rascunho editado nao e sobrescrito por nova leitura`() {
        val vm = viewModel(Fakes())
        vm.form.baseUrl = "https://outro.exemplo.com/v1"
        vm.form.apiKeyInput = "chave-digitada"
        vm.form.agentForm = vm.form.agentForm.copy(separateProfiles = true, lockedModel = "bloqueado-x")
        // Mesma tela recriada (rotação): o rascunho é do ViewModel; um load a mais é ignorado.
        vm.form.load(saved, CleartextPolicy.HttpsOnly)
        assertEquals("https://outro.exemplo.com/v1", vm.form.baseUrl)
        assertEquals("chave-digitada", vm.form.apiKeyInput)
        assertTrue(vm.form.agentForm.separateProfiles)
        assertEquals("bloqueado-x", vm.form.agentForm.lockedModel)
    }

    @Test
    fun `instalacao nova sugere o alias padrao e nao marca url vazia como erro`() {
        val vm = viewModel(Fakes(), AppSettings())
        assertEquals(AgentSettings.DEFAULT_UNLOCKED_MODEL, vm.form.model)
        assertNull(vm.form.baseUrlError)
    }

    @Test
    fun `url http salva aparece com erro ja ao abrir em release`() {
        val vm = viewModel(Fakes(), saved.copy(baseUrl = "http://192.168.0.2:4000"))
        assertEquals(SettingsFieldError.CLEARTEXT_NOT_ALLOWED, vm.form.baseUrlError)
    }

    @Test
    fun `acao em curso segue no escopo do ViewModel e para a previa ao sair`() {
        val fakes = Fakes()
        val store = ViewModelStore()
        val vm = ViewModelProvider.create(store, viewModelFactory { initializer { viewModel(fakes) } })[SettingsViewModel::class]
        val started = CompletableDeferred<Unit>()
        vm.form.previewJob = vm.scope.launch {
            started.complete(Unit)
            awaitCancellation()
        }
        assertTrue(started.isCompleted)
        assertFalse(vm.form.previewJob!!.isCancelled)
        // Sair de Configurações (entrada de navegação removida) limpa o ViewModel.
        store.clear()
        assertTrue(vm.form.previewJob!!.isCancelled)
        assertEquals(1, fakes.previewStops)
    }
}
