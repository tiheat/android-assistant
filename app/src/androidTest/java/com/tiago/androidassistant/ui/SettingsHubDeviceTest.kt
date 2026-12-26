package com.tiago.androidassistant.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.tiago.androidassistant.R
import com.tiago.androidassistant.audio.stt.TranscriptionConfig
import com.tiago.androidassistant.audio.targetContext
import com.tiago.androidassistant.audio.tts.RemoteTtsConfig
import com.tiago.androidassistant.data.AgentSettings
import com.tiago.androidassistant.data.AppSettings
import com.tiago.androidassistant.data.ListeningMode
import com.tiago.androidassistant.data.SttMode
import com.tiago.androidassistant.data.VoiceSettings
import com.tiago.androidassistant.e2e.Full
import com.tiago.androidassistant.llm.LlmConfig
import com.tiago.androidassistant.llm.LlmException
import com.tiago.androidassistant.llm.ModelCatalogResult
import com.tiago.androidassistant.llm.ModelCategory
import com.tiago.androidassistant.llm.ServerModel
import com.tiago.androidassistant.net.CleartextPolicy
import com.tiago.androidassistant.ui.designsystem.AppearanceSettings
import com.tiago.androidassistant.ui.designsystem.LumeTheme
import com.tiago.androidassistant.ui.settings.SettingsBackend
import com.tiago.androidassistant.ui.settings.SettingsCallbacks
import com.tiago.androidassistant.ui.settings.SettingsContent
import com.tiago.androidassistant.ui.settings.SettingsPage
import com.tiago.androidassistant.ui.settings.SettingsStrings
import com.tiago.androidassistant.ui.settings.SettingsSystemState
import com.tiago.androidassistant.ui.settings.SettingsViewModel
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Configurações em hub + páginas (issues #86 e #95, ADR 0033) com o conteúdo de verdade
 * ([SettingsContent]) e um backend fake: navegação e voltar, Salvar por página, área de resultado
 * com Detalhes, seletor de modelos pré-filtrado, cartão Escuta e lista e detalhe em tela larga.
 */
@Full
@RunWith(AndroidJUnit4::class)
class SettingsHubDeviceTest {

    @get:Rule
    val compose = createComposeRule()

    private fun str(id: Int, vararg args: Any) = targetContext.getString(id, *args)

    private class Backend(var settings: AppSettings) : SettingsBackend {
        val mode = MutableStateFlow(ListeningMode.ALWAYS)
        val active = MutableStateFlow(true)
        var saves = 0
        var chat: suspend () -> String? = { "ok" }
        override val cleartextPolicy = CleartextPolicy.HttpsOnly
        override suspend fun read() = settings
        override suspend fun saveConnection(baseUrl: String, model: String, systemPrompt: String, apiKey: String?) {
            saves++
            settings = settings.copy(baseUrl = baseUrl, model = model, systemPrompt = systemPrompt)
        }
        override suspend fun clearApiKey() = Unit
        override suspend fun saveVoice(voice: VoiceSettings) {
            saves++
        }
        override suspend fun saveTranscription(mode: SttMode, model: String) = Unit
        override suspend fun saveAgent(settings: AgentSettings, lockedApiKey: String?, unlockedApiKey: String?) = Unit
        override suspend fun clearAgentProfileKey(locked: Boolean) = Unit
        override suspend fun testChat(config: LlmConfig): String? = chat()
        override suspend fun testTranscription(config: TranscriptionConfig) = Unit
        override suspend fun previewVoice(config: RemoteTtsConfig, text: String) = Unit
        override fun stopVoicePreview() = Unit
        override suspend fun listModels(config: LlmConfig) = ModelCatalogResult(
            listOf(
                ServerModel("medio", ModelCategory.CHAT),
                ServerModel("leve", ModelCategory.CHAT),
                ServerModel("voz-tts", ModelCategory.TTS),
                ServerModel("ouvido-stt", ModelCategory.STT),
            ),
            typed = true,
        )
        override suspend fun needsLocalNetwork(baseUrl: String) = false
        override fun localNetworkGranted() = true
        override val listeningMode = mode
        override val sessionActive = active
        override suspend fun setListeningMode(mode: ListeningMode) {
            this.mode.value = mode
        }
        override fun startListening(): String? {
            active.value = true
            return null
        }
        override fun stopListening() {
            active.value = false
        }
    }

    private val saved = AppSettings(baseUrl = "https://litellm.casa.lan", model = "medio", apiKey = "sk-x", agent = AgentSettings(lockedModel = "leve"))

    private lateinit var vm: SettingsViewModel
    private var exits = 0
    private val modes = mutableListOf<ListeningMode>()

    private fun render(backend: Backend, page: SettingsPage = SettingsPage.HUB, width: Dp = 360.dp, height: Dp = 760.dp) {
        compose.setContent {
            LumeTheme(reducedMotion = true) {
                Box(Modifier.requiredSize(width, height)) {
                    vm = remember {
                        SettingsViewModel(backend, SettingsStrings { id, args -> targetContext.getString(id, *args) }, page)
                    }
                    val mode by backend.mode.collectAsState()
                    val active by backend.active.collectAsState()
                    SettingsContent(
                        viewModel = vm,
                        appearance = AppearanceSettings(),
                        system = SettingsSystemState(ignoringBattery = false),
                        listeningMode = mode,
                        listening = active,
                        callbacks = SettingsCallbacks(onChooseListeningMode = {
                            modes += it
                            vm.applyListeningMode(it, micGranted = true)
                        }),
                        onBack = { exits++ },
                    )
                }
            }
        }
        compose.waitForIdle()
    }

    private fun openRow(page: Int) {
        compose.onNode(hasContentDescription(str(page), substring = true)).performScrollTo().performClick()
        compose.waitForIdle()
    }

    /** U-15: hub com resumo e selo; a linha abre a página e o voltar sobe ao hub. */
    @Test
    fun u15_hubAbrePaginaEVoltarSobe() {
        render(Backend(saved))
        compose.onNodeWithText("litellm.casa.lan · medio", useUnmergedTree = true).assertExists()
        compose.onNodeWithText(str(R.string.settings_badge_key_saved), useUnmergedTree = true).assertExists()
        compose.onNodeWithText(str(R.string.settings_summary_system_with_warning, str(R.string.settings_summary_listen_always), str(R.string.settings_summary_warning_battery)), useUnmergedTree = true).assertExists()
        openRow(R.string.settings_page_connection)
        compose.onNodeWithText(str(R.string.settings_section_server)).assertExists()
        compose.onNodeWithContentDescription(str(R.string.action_back)).performClick()
        compose.waitForIdle()
        assertEquals(SettingsPage.HUB, vm.page)
        compose.onNodeWithContentDescription(str(R.string.action_back)).performClick()
        compose.waitForIdle()
        assertEquals(1, exits)
    }

    /** U-16: Salvar desabilitado sem mudança; editar marca "Não salvo"; sair pede para descartar. */
    @Test
    fun u16_salvarPorPaginaENaoSalvoPedeConfirmacaoAoSair() {
        val backend = Backend(saved)
        render(backend, SettingsPage.CONNECTION)
        compose.onNodeWithText(str(R.string.settings_save)).assertIsNotEnabled()
        // Campos de texto visíveis: URL base e API key (o prompt fica no Avançado recolhido).
        compose.onAllNodes(hasSetTextAction())[1].performTextInput("sk-nova")
        compose.onNodeWithText(str(R.string.settings_unsaved_hint)).assertExists()
        compose.onNodeWithText(str(R.string.settings_save)).assertIsEnabled()
        compose.onNodeWithContentDescription(str(R.string.action_back)).performClick()
        compose.waitForIdle()
        compose.onNodeWithText(str(R.string.settings_badge_unsaved), useUnmergedTree = true).assertExists()
        compose.onNodeWithContentDescription(str(R.string.action_back)).performClick()
        compose.onNodeWithText(str(R.string.settings_discard_title)).assertExists()
        compose.onNodeWithText(str(R.string.settings_discard_save_all)).performClick()
        compose.waitForIdle()
        assertEquals(1, backend.saves)
        assertEquals(1, exits)
    }

    /** U-17: resultado acima do rodapé, curto; Detalhes abre os dados técnicos sem a chave. */
    @Test
    fun u17_resultadoCurtoComDetalhesRecolhiveis() {
        val backend = Backend(saved).apply { chat = { throw LlmException.Http(401, "corpo-secreto") } }
        render(backend, SettingsPage.CONNECTION)
        compose.onNodeWithText(str(R.string.settings_test_connection)).performClick()
        compose.waitUntil(5_000) { compose.onAllNodesWithText(str(R.string.settings_result_key_refused)).fetchSemanticsNodes().isNotEmpty() }
        compose.onAllNodesWithText("401", substring = true).assertCountEquals(0)
        compose.onNodeWithContentDescription(str(R.string.settings_feedback_details_error_cd)).performClick()
        compose.onNodeWithText("401", substring = true).assertExists()
        compose.onAllNodesWithText("sk-x", substring = true).assertCountEquals(0)
        compose.onAllNodesWithText("corpo-secreto", substring = true).assertCountEquals(0)
        compose.onNodeWithContentDescription(str(R.string.settings_feedback_close)).performClick()
        compose.onAllNodesWithText(str(R.string.settings_result_key_refused)).assertCountEquals(0)
    }

    /** U-18: seletor pré-filtrado pelo campo (voz), "Mostrar todos" e escolha entra no rascunho. */
    @Test
    fun u18_seletorPreFiltradoMostrarTodosEEscolha() {
        render(Backend(saved.copy(voice = VoiceSettings(engine = com.tiago.androidassistant.data.TtsEngine.LITELLM))), SettingsPage.VOICE)
        compose.onNode(hasContentDescription(str(R.string.settings_voice_model_label), substring = true)).performScrollTo().performClick()
        compose.waitUntil(5_000) { compose.onAllNodesWithText("voz-tts").fetchSemanticsNodes().isNotEmpty() }
        compose.onAllNodesWithText("leve").assertCountEquals(0)
        compose.onAllNodesWithText("Digitar outro nome", substring = true).assertCountEquals(0)
        compose.onAllNodesWithText("Atualizar lista", substring = true).assertCountEquals(0)
        compose.onNodeWithText(str(R.string.settings_picker_show_all)).performClick()
        compose.onNodeWithText("leve").assertExists()
        compose.onNodeWithText("voz-tts").performClick()
        compose.waitForIdle()
        assertEquals("voz-tts", vm.form.voice.model)
        compose.onNodeWithText(str(R.string.settings_unsaved_hint)).assertExists()
    }

    /** U-19: cartão Escuta com 3 opções, "Ouvindo agora" e "Parar escuta agora" (issue #95). */
    @Test
    fun u19_cartaoEscutaTresOpcoesEPararAgora() {
        val backend = Backend(saved)
        render(backend, SettingsPage.SYSTEM)
        compose.onNodeWithText(str(R.string.settings_listen_off)).assertExists()
        compose.onNodeWithText(str(R.string.settings_listen_app_open)).assertExists()
        compose.onNodeWithText(str(R.string.settings_listen_always)).assertExists()
        compose.onNodeWithText(str(R.string.settings_listen_now)).assertExists()
        compose.onNodeWithText(str(R.string.settings_battery_button)).assertExists()
        compose.onNodeWithText(str(R.string.settings_listen_app_open)).performClick()
        compose.waitForIdle()
        assertEquals(listOf(ListeningMode.APP_OPEN), modes)
        compose.onAllNodesWithText(str(R.string.settings_battery_button)).assertCountEquals(0)
        compose.onNodeWithText(str(R.string.settings_listen_stop_now)).performScrollTo().performClick()
        compose.waitForIdle()
        assertEquals(ListeningMode.OFF, backend.mode.value)
        compose.onNodeWithText(str(R.string.settings_listen_stopped)).assertExists()
        compose.onNodeWithText(str(R.string.settings_result_listening_stopped)).assertExists()
        compose.onAllNodesWithText(str(R.string.settings_listen_stop_now)).assertCountEquals(0)
    }

    /** U-20: largura ≥ 600 dp mostra lista e detalhe lado a lado; tocar outra linha troca o detalhe. */
    @Test
    fun u20_duasColunasListaEDetalhe() {
        render(Backend(saved), width = 840.dp, height = 600.dp)
        compose.onNodeWithText(str(R.string.settings_group_assistant).uppercase()).assertExists()
        compose.onNodeWithText(str(R.string.settings_section_server)).assertExists()
        openRow(R.string.settings_page_agent)
        compose.onNodeWithText(str(R.string.settings_agent_section_tools).uppercase()).assertExists()
        assertTrue(vm.page == SettingsPage.AGENT)
    }
}

