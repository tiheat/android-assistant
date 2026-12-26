package com.tiago.androidassistant.ui.preview

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.tooling.preview.Preview
import com.tiago.androidassistant.core.AssistantState
import com.tiago.androidassistant.core.ConversationMessage
import com.tiago.androidassistant.core.MessageKind
import com.tiago.androidassistant.core.MessageRole
import com.tiago.androidassistant.core.MessageStatus
import com.tiago.androidassistant.core.ToolActivity
import com.tiago.androidassistant.core.ToolActivityState
import com.tiago.androidassistant.ui.assistant.AssistantActions
import com.tiago.androidassistant.ui.assistant.AssistantContent
import com.tiago.androidassistant.ui.assistant.AssistantUiState
import com.tiago.androidassistant.ui.assistant.ConversationItem
import com.tiago.androidassistant.ui.designsystem.AppTheme
import com.tiago.androidassistant.ui.designsystem.AppearanceMode
import com.tiago.androidassistant.ui.designsystem.AppearanceSettings
import com.tiago.androidassistant.ui.designsystem.LumeBackground
import com.tiago.androidassistant.ui.designsystem.LumeButton
import com.tiago.androidassistant.ui.designsystem.LumeButtonVariant
import com.tiago.androidassistant.ui.designsystem.LumeComposer
import com.tiago.androidassistant.ui.designsystem.LumeComposerButton
import com.tiago.androidassistant.ui.designsystem.LumeIcons
import com.tiago.androidassistant.ui.designsystem.LumeOrb
import com.tiago.androidassistant.ui.designsystem.LumeOrbPhase
import com.tiago.androidassistant.ui.designsystem.LumeSectionLabel
import com.tiago.androidassistant.ui.designsystem.LumeSettingsScaffold
import com.tiago.androidassistant.ui.designsystem.LumeSettingsSection
import com.tiago.androidassistant.ui.designsystem.LumeStatusChip
import com.tiago.androidassistant.ui.designsystem.LumeSystemBars
import com.tiago.androidassistant.ui.designsystem.LumeTheme
import com.tiago.androidassistant.ui.designsystem.LumeThemeId
import com.tiago.androidassistant.ui.settings.AgentForm
import com.tiago.androidassistant.ui.settings.AgentProfileForm
import com.tiago.androidassistant.ui.settings.AgentSettingsSection
import com.tiago.androidassistant.ui.settings.AlwaysListeningCard
import com.tiago.androidassistant.ui.settings.AppearanceSection
import com.tiago.androidassistant.ui.settings.AssistantRoleCard
import com.tiago.androidassistant.ui.settings.AssistantRoleState
import com.tiago.androidassistant.ui.settings.ConnectionCard
import com.tiago.androidassistant.ui.settings.ConnectionForm
import com.tiago.androidassistant.ui.settings.FallbackState
import com.tiago.androidassistant.ui.settings.Feedback
import com.tiago.androidassistant.ui.settings.PanelFallbackCard
import com.tiago.androidassistant.ui.settings.PanelFallbackStatus
import com.tiago.androidassistant.ui.settings.VoiceForm
import com.tiago.androidassistant.ui.settings.VoiceSettingsSection
import com.tiago.androidassistant.data.TtsEngine
import com.tiago.androidassistant.data.VoiceSettings
import com.tiago.androidassistant.ui.settings.TranscriptionCard
import com.tiago.androidassistant.ui.settings.TranscriptionForm
import com.tiago.androidassistant.data.SttMode
import com.tiago.androidassistant.voice.AssistPanel

/**
 * Catálogo das telas/estados do Lume v2 com dados de exemplo. Alimenta as `@Preview` do Android
 * Studio e a `DesignPreviewActivity` (só no debug), usada para gerar os prints dos PRs.
 * Animações ficam no fallback estático para a captura ser determinística.
 */
object LumePreviewCatalog {
    private val question = ConversationMessage(1, MessageRole.USER, "Que horas são em Tóquio?")
    private val streaming = ConversationMessage(2, MessageRole.ASSISTANT, "Agora em Tóquio são 21h", MessageStatus.STREAMING)
    private val answered = ConversationMessage(2, MessageRole.ASSISTANT, "Agora em Tóquio são 21h42.")

    // Fases 3/4 (ADR 0026): ação sensível e pedido que espera o desbloqueio (dados fictícios).
    // Itens separados do modo agêntico (issue #80, ADR 0030): fala intermediária, cartão e resposta.
    private val garage = ConversationMessage(1, MessageRole.USER, "Abre a garagem")
    private val garageCard = actions(2, "Executar o comando abrir garagem" to ToolActivityState.AWAITING_CONFIRMATION)
    private val confirmQuestion = interim(3, "Posso executar o comando abrir garagem? Diga sim ou não.")
    private val lightRequest = ConversationMessage(1, MessageRole.USER, "Acende a luz da cozinha")
    private val unlockCard = actions(2, "Ligar luz em cozinha" to ToolActivityState.AWAITING_UNLOCK)
    private val unlockAsk = ConversationMessage(3, MessageRole.ASSISTANT, "Preciso que você desbloqueie o celular para ligar luz em cozinha.")

    private val homeRequest = ConversationMessage(1, MessageRole.USER, "Acende a luz da sala e vê se vai chover amanhã")
    private val waitPhrase = interim(2, "Um momento, vou verificar.")
    private val homeCard = actions(3, "Ligar luz em sala" to ToolActivityState.DONE, "Consultar a previsão do tempo" to ToolActivityState.DONE)
    private val homeRunning = actions(3, "Ligar luz em sala" to ToolActivityState.DONE, "Consultar a previsão do tempo" to ToolActivityState.RUNNING)
    private val homeReply = ConversationMessage(4, MessageRole.ASSISTANT, "Pronto, a luz da sala está acesa. Amanhã não deve chover.")
    private val searchRequest = ConversationMessage(1, MessageRole.USER, "Quem ganhou o jogo de ontem?")
    private val searchPreamble = interim(2, "Vou pesquisar.")
    private val searchCard = actions(3, "Pesquisar na web" to ToolActivityState.DONE)
    private val searchStreaming = ConversationMessage(4, MessageRole.ASSISTANT, "O time da casa venceu por 2 a 1", MessageStatus.STREAMING)
    private val outcomesCard = actions(
        2,
        "Ligar luz em varanda" to ToolActivityState.FAILED,
        "Consultar a casa" to ToolActivityState.TIMED_OUT,
        "Executar o comando abrir portão" to ToolActivityState.DECLINED,
        "Usar uma ferramenta não oferecida" to ToolActivityState.DENIED,
        "Pesquisar na web" to ToolActivityState.INTERRUPTED,
    )

    private fun interim(id: Long, text: String) = ConversationMessage(id, MessageRole.ASSISTANT, text, kind = MessageKind.INTERIM)

    private fun actions(id: Long, vararg items: Pair<String, ToolActivityState>) = ConversationMessage(
        id,
        MessageRole.ASSISTANT,
        "",
        kind = MessageKind.ACTIONS,
        actions = items.map { (label, state) -> ToolActivity(label, state) },
    )

    /** Estados da tela principal (nome → estado). */
    val mainStates: Map<String, AssistantUiState> = linkedMapOf(
        "idle" to AssistantUiState(configured = true),
        "download" to AssistantUiState(status = AssistantState.Preparing(0.42f), configured = true, alwaysListening = true),
        "listen" to AssistantUiState(status = AssistantState.Listening, configured = true, alwaysListening = true),
        // Conversa iniciada e de volta à espera: sem o selo "Ouvindo 'oi, Lume'" (issue #83).
        "listen-chat" to AssistantUiState(status = AssistantState.Listening, configured = true, alwaysListening = true, messages = listOf(question, answered)),
        "capture" to AssistantUiState(status = AssistantState.Capturing(), configured = true),
        "transcribe" to AssistantUiState(status = AssistantState.Transcribing, configured = true),
        // Issue #98: fala já transcrita (wake word ou microfone, a mesma apresentação) no campo do composer.
        "transcribe-text" to AssistantUiState(status = AssistantState.Transcribing, configured = true, voiceDraft = "Acende a luz da sala"),
        "transcribe-chat" to AssistantUiState(status = AssistantState.Transcribing, configured = true, messages = listOf(question, answered)),
        "think" to AssistantUiState(status = AssistantState.Thinking, configured = true, messages = listOf(question, streaming)),
        "speak" to AssistantUiState(status = AssistantState.Speaking, configured = true, messages = listOf(question, streaming)),
        // ADR 0031: texto completo, TTS terminando, wake word e envio já liberados (orelhas; Parar no composer).
        "speak-listening" to AssistantUiState(status = AssistantState.SpeakingListening, configured = true, alwaysListening = true, messages = listOf(question, answered)),
        // Issue #94: microfone do composer ouvindo um comando, já com conversa.
        "capture-chat" to AssistantUiState(status = AssistantState.Capturing(speechDetected = true), configured = true, messages = listOf(question, answered)),
        "confirm" to AssistantUiState(status = AssistantState.Confirming(), configured = true, messages = listOf(garage, garageCard, confirmQuestion)),
        "agent-done" to AssistantUiState(status = AssistantState.Speaking, configured = true, messages = listOf(homeRequest, waitPhrase, homeCard, homeReply)),
        "agent-running" to AssistantUiState(status = AssistantState.Thinking, configured = true, messages = listOf(homeRequest, waitPhrase, homeRunning)),
        "agent-search" to AssistantUiState(status = AssistantState.Speaking, configured = true, messages = listOf(searchRequest, searchPreamble, searchCard, searchStreaming)),
        "error" to AssistantUiState(status = AssistantState.Error("Falha ao baixar modelo: timeout"), configured = true),
        "denied" to AssistantUiState(configured = true, micPermissionDenied = true, notice = "Permissão de microfone negada."),
    )

    /** Estados do painel (nome → estado). */
    val panelStates: Map<String, AssistantUiState> = linkedMapOf(
        "panel-listening" to AssistantUiState(status = AssistantState.Capturing()),
        "panel-transcribing" to AssistantUiState(status = AssistantState.Transcribing),
        "panel-thinking" to AssistantUiState(status = AssistantState.Thinking, messages = listOf(question, streaming)),
        "panel-speaking" to AssistantUiState(status = AssistantState.Speaking, messages = listOf(question, streaming)),
        "panel-speaking-listening" to AssistantUiState(status = AssistantState.SpeakingListening, messages = listOf(question, answered)),
        "panel-error" to AssistantUiState(status = AssistantState.Listening, messages = listOf(question), notice = "Erro do LLM: HTTP 502"),
        "panel-confirming" to AssistantUiState(status = AssistantState.Confirming(), messages = listOf(garage, garageCard, confirmQuestion)),
        "panel-awaiting-unlock" to AssistantUiState(messages = listOf(lightRequest, unlockCard, unlockAsk), awaitingUnlock = true),
        "panel-agent-done" to AssistantUiState(status = AssistantState.Speaking, messages = listOf(homeRequest, waitPhrase, homeCard, homeReply)),
        "panel-unlock-expired" to AssistantUiState(
            messages = listOf(lightRequest, unlockCard.copy(actions = unlockCard.actions.map { it.copy(state = ToolActivityState.TIMED_OUT) }), unlockAsk),
            notice = com.tiago.androidassistant.core.AssistantController.NOTICE_UNLOCK_EXPIRED,
        ),
    )

    /** Estados do cartão *Transcrição da fala* (nome → formulário). */
    val transcriptionStates: Map<String, TranscriptionForm> = linkedMapOf(
        "settings-stt-device" to TranscriptionForm(mode = SttMode.ON_DEVICE),
        "settings-stt-litellm" to TranscriptionForm(
            mode = SttMode.LITELLM,
            feedback = Feedback("Tudo certo: openai/gpt-transcribe respondeu.", isError = false),
        ),
        "settings-stt-testing" to TranscriptionForm(mode = SttMode.LITELLM, busy = true, testing = true),
        "settings-stt-error" to TranscriptionForm(
            mode = SttMode.LITELLM,
            model = "anthropic/claude-haiku",
            feedback = Feedback("HTTP 400: o modelo não aceita transcrição de áudio.", isError = true),
        ),
    )

    /** Estados de Configurações → Agente (nome → formulário; dados fictícios, ADR 0024). */
    val agentStates: Map<String, AgentForm> = linkedMapOf(
        "settings-agent-default" to AgentForm(feedback = Feedback("Agente salvo.", isError = false)),
        "settings-agent-locked-writes" to AgentForm(lockedReversibleWrites = true),
        "settings-agent-profiles" to AgentForm(
            separateProfiles = true,
            lockedProfile = AgentProfileForm("leve", "ha_leitura", hasStoredKey = true),
            unlockedProfile = AgentProfileForm("medio", "ha"),
        ),
        "settings-agent-off" to AgentForm(enabled = false),
    )

    val screens: List<String> = mainStates.keys.toList() + panelStates.keys +
        listOf(
            "settings-appearance", "settings-system", "settings-voice-device", "settings-voice-litellm",
            "settings-voice-custom",
        ) + transcriptionStates.keys + listOf("settings-connection") + agentStates.keys + listOf("ds-gallery", "ds-conversation", "backdrop")

    private const val MOTION_SUFFIX = "-motion"

    /** Sufixo "-typing" (ex.: "listen-chat-typing"): principal como se o teclado estivesse aberto. */
    private const val TYPING_SUFFIX = "-typing"

    /** Texto já digitado no composer (com ele o botão vira Enviar), por nome de tela completo. */
    private val mainInputs: Map<String, String> = mapOf(
        "speak-listening-typing" to "E em Paris?",
        "think-typing" to "Na verdade, e em Paris?",
    )

    @Composable
    fun Render(screen: String, themeId: LumeThemeId, dark: Boolean) {
        // Sufixo "-motion" (ex.: "listen-motion") liga as animações, para capturar quadros do movimento;
        // sem ele, tudo fica no fallback estático (prints reproduzíveis).
        LumeTheme(themeId = themeId, isDarkOverride = dark, reducedMotion = !screen.endsWith(MOTION_SUFFIX)) {
            LumeSystemBars()
            Screen(screen.removeSuffix(MOTION_SUFFIX), themeId, dark)
        }
    }

    @Composable
    private fun Screen(screen: String, themeId: LumeThemeId, dark: Boolean) {
        val typing = screen.endsWith(TYPING_SUFFIX)
        val main = screen.removeSuffix(TYPING_SUFFIX)
        mainStates[main]?.let {
            val ignoringBattery = main != "listen" && main != "listen-chat"
            // Sem o sufixo, o teclado de verdade (WindowInsets) decide, como no app.
            if (typing) {
                AssistantContent(ui = it, ignoringBattery = ignoringBattery, actions = AssistantActions(), typing = true, initialInput = mainInputs[screen].orEmpty())
            } else {
                AssistantContent(ui = it, ignoringBattery = ignoringBattery, actions = AssistantActions(), initialInput = mainInputs[screen].orEmpty())
            }
            return
        }
        panelStates[screen]?.let {
            LumeBackground { }
            AssistPanel(ui = it, since = 0L, onDismissStart = {}, onDismissed = {}, onOpen = {})
            return
        }
        when (screen) {
            "settings-appearance" -> LumeSettingsScaffold("Configurações", "Voltar", {}, kicker = "Ajustes") {
                AppearanceSection(
                    AppearanceSettings(themeId, if (dark) AppearanceMode.DARK else AppearanceMode.SYSTEM),
                    onMode = {},
                    onTheme = {},
                )
            }
            "settings-system" -> LumeSettingsScaffold("Configurações", "Voltar", {}, kicker = "Ajustes") {
                LumeSettingsSection("Sistema") {
                    AssistantRoleCard(AssistantRoleState.DEFAULT, onAction = {})
                    PanelFallbackCard(PanelFallbackStatus(FallbackState.BLOCKED, FallbackState.ALLOWED), {}, {})
                }
                LumeSettingsSection("Escuta") {
                    AlwaysListeningCard(ignoringBattery = false, onAllow = {}, onOpenBatterySettings = {})
                }
            }
            "settings-voice-device" -> LumeSettingsScaffold("Configurações", "Voltar", {}, kicker = "Ajustes") {
                VoiceSettingsSection(VoiceForm(VoiceSettings()), onChange = {}, onSave = {}, onPreview = {})
            }
            "settings-voice-litellm" -> LumeSettingsScaffold("Configurações", "Voltar", {}, kicker = "Ajustes") {
                VoiceSettingsSection(
                    VoiceForm(VoiceSettings(engine = TtsEngine.LITELLM), feedback = Feedback("Voz salva.", isError = false)),
                    onChange = {}, onSave = {}, onPreview = {},
                )
            }
            "settings-voice-custom" -> LumeSettingsScaffold("Configurações", "Voltar", {}, kicker = "Ajustes") {
                VoiceSettingsSection(
                    VoiceForm(
                        VoiceSettings(engine = TtsEngine.LITELLM, voice = "cedar", instructions = "Fale baixinho, devagar e com calma."),
                        previewing = true,
                        feedback = Feedback("Não foi possível gerar a amostra. A chave da API foi recusada pelo servidor (HTTP 401).", isError = true),
                    ),
                    onChange = {}, onSave = {}, onPreview = {},
                )
            }
            "settings-connection" -> LumeSettingsScaffold("Configurações", "Voltar", {}, kicker = "Ajustes") {
                LumeSettingsSection("Conexão") {
                    ConnectionCard(
                        form = ConnectionForm(
                            baseUrl = "http://192.168.1.10:4000/v1",
                            model = "claude-sonnet-4",
                            systemPrompt = "Você é um assistente prestativo e responde em português do Brasil.",
                            hasStoredKey = true,
                            feedback = Feedback("Tudo certo: conexão OK (“ok”)", isError = false),
                            baseUrlWarning = "Build de debug: http:// é aceito sem criptografia só para desenvolvimento local.",
                        ),
                        onBaseUrl = {}, onModel = {}, onApiKey = {}, onSystemPrompt = {},
                        onRemoveKey = {}, onSave = {}, onTest = {},
                    )
                }
            }
            in transcriptionStates -> LumeSettingsScaffold("Configurações", "Voltar", {}, kicker = "Ajustes") {
                LumeSettingsSection("Transcrição da fala") {
                    TranscriptionCard(
                        form = checkNotNull(transcriptionStates[screen]),
                        onMode = {}, onModel = {}, onSave = {}, onTest = {},
                    )
                }
            }
            in agentStates -> LumeSettingsScaffold("Configurações", "Voltar", {}, kicker = "Ajustes") {
                LumeSettingsSection("Agente") {
                    AgentSettingsSection(
                        form = checkNotNull(agentStates[screen]),
                        onChange = {}, onRemoveProfileKey = {}, onSave = {},
                    )
                }
            }
            "ds-conversation" -> ConversationGallery()
            // Só o fundo (círculos de brilho): estático nas previews; "backdrop-motion" liga a deriva/respiração.
            "backdrop" -> LumeBackground { }
            else -> Gallery()
        }
    }

    /** Componentes da conversa do modo agêntico (issue #80) com todos os estados do cartão. */
    @Composable
    private fun ConversationGallery() {
        LumeBackground {
            Column(
                verticalArrangement = Arrangement.spacedBy(AppTheme.spacing.md),
                modifier = Modifier
                    .fillMaxSize()
                    .systemBarsPadding()
                    .verticalScroll(rememberScrollState())
                    .padding(AppTheme.spacing.screenH),
            ) {
                LumeSectionLabel("Conversa · modo agêntico")
                ConversationItem(waitPhrase)
                ConversationItem(homeRunning)
                ConversationItem(garageCard)
                ConversationItem(unlockCard)
                ConversationItem(outcomesCard)
            }
        }
    }

    @OptIn(ExperimentalLayoutApi::class)
    @Composable
    private fun Gallery() {
        LumeBackground {
            Column(
                verticalArrangement = Arrangement.spacedBy(AppTheme.spacing.md),
                modifier = Modifier
                    .fillMaxSize()
                    .systemBarsPadding()
                    .verticalScroll(rememberScrollState())
                    .padding(AppTheme.spacing.screenH),
            ) {
                LumeSectionLabel("Carinha · estados")
                FlowRow(horizontalArrangement = Arrangement.spacedBy(AppTheme.spacing.sm), verticalArrangement = Arrangement.spacedBy(AppTheme.spacing.sm)) {
                    for (phase in LumeOrbPhase.entries) {
                        Column {
                            LumeOrb(phase, AppTheme.sizes.orbHeader, ringed = false, progress = if (phase == LumeOrbPhase.DOWNLOAD) 0.42f else null)
                            LumeStatusChip(phase.name.lowercase())
                        }
                    }
                }
                LumeSectionLabel("Carinha · falando e já ouvindo (orelhas)")
                LumeOrb(LumeOrbPhase.SPEAK, AppTheme.sizes.orbHeader, ringed = false, ears = true)
                LumeSectionLabel("Composer · voz, ouvindo, Enviar e Parar")
                LumeComposer("", {}, "Digite uma mensagem…", LumeComposerButton.VOICE, "Falar um comando", {})
                LumeComposer("", {}, "Digite uma mensagem…", LumeComposerButton.LISTENING, "Ouvindo. Toque para cancelar", {})
                LumeComposer("E em Paris?", {}, "Digite uma mensagem…", LumeComposerButton.SEND, "Enviar", {})
                LumeComposer("", {}, "Digite uma mensagem…", LumeComposerButton.STOP, "Parar a resposta", {})
                LumeSectionLabel("Selo · mini ondas")
                Row(horizontalArrangement = Arrangement.spacedBy(AppTheme.spacing.sm)) {
                    // Ouvindo: ondas em movimento (aqui, com a animação do sistema ligada); parado: barras na altura base.
                    LumeStatusChip("ouvindo", waves = true, wavesMoving = true)
                    LumeStatusChip("parado", waves = true, wavesMoving = false)
                }
                LumeSectionLabel("Ícones")
                FlowRow(horizontalArrangement = Arrangement.spacedBy(AppTheme.spacing.md), verticalArrangement = Arrangement.spacedBy(AppTheme.spacing.sm)) {
                    for (icon in LumeIcons.all) Icon(icon, contentDescription = null, tint = AppTheme.colors.onBackground, modifier = Modifier.size(AppTheme.sizes.icon))
                }
                LumeSectionLabel("Botões")
                LumeButton("Primário", {}, icon = LumeIcons.Mic)
                LumeButton("Soft", {}, variant = LumeButtonVariant.SOFT, icon = LumeIcons.Stop)
                LumeButton("Warm", {}, variant = LumeButtonVariant.WARM, icon = LumeIcons.Close)
                LumeButton("Mute", {}, variant = LumeButtonVariant.MUTE)
                LumeButton("Desabilitado", {}, enabled = false)
            }
        }
    }
}

// --- @Preview do Android Studio (mesmos dados do catálogo) -----------------------------------

@Preview(name = "Principal · desligado · Creme claro", widthDp = 360, heightDp = 800)
@Composable
private fun PreviewIdle() = LumePreviewCatalog.Render("idle", LumeThemeId.CREME, dark = false)

@Preview(name = "Principal · baixando · Creme claro", widthDp = 360, heightDp = 800)
@Composable
private fun PreviewDownload() = LumePreviewCatalog.Render("download", LumeThemeId.CREME, dark = false)

@Preview(name = "Principal · ouvindo · Creme claro", widthDp = 360, heightDp = 800)
@Composable
private fun PreviewListenCremeLight() = LumePreviewCatalog.Render("listen", LumeThemeId.CREME, dark = false)

@Preview(name = "Principal · ouvindo · Creme escuro", widthDp = 360, heightDp = 800)
@Composable
private fun PreviewListenCremeDark() = LumePreviewCatalog.Render("listen", LumeThemeId.CREME, dark = true)

@Preview(name = "Principal · ouvindo · Maré claro", widthDp = 360, heightDp = 800)
@Composable
private fun PreviewListenMareLight() = LumePreviewCatalog.Render("listen", LumeThemeId.MARE, dark = false)

@Preview(name = "Principal · ouvindo · Maré escuro", widthDp = 360, heightDp = 800)
@Composable
private fun PreviewListenMareDark() = LumePreviewCatalog.Render("listen", LumeThemeId.MARE, dark = true)

@Preview(name = "Principal · ouvindo · Lavanda claro", widthDp = 360, heightDp = 800)
@Composable
private fun PreviewListenLavandaLight() = LumePreviewCatalog.Render("listen", LumeThemeId.LAVANDA, dark = false)

@Preview(name = "Principal · ouvindo · Lavanda escuro", widthDp = 360, heightDp = 800)
@Composable
private fun PreviewListenLavandaDark() = LumePreviewCatalog.Render("listen", LumeThemeId.LAVANDA, dark = true)

@Preview(name = "Principal · ouvindo · Floresta claro", widthDp = 360, heightDp = 800)
@Composable
private fun PreviewListenFlorestaLight() = LumePreviewCatalog.Render("listen", LumeThemeId.FLORESTA, dark = false)

@Preview(name = "Principal · ouvindo · Floresta escuro", widthDp = 360, heightDp = 800)
@Composable
private fun PreviewListenFlorestaDark() = LumePreviewCatalog.Render("listen", LumeThemeId.FLORESTA, dark = true)

@Preview(name = "Fundo · círculos estáticos · Creme claro", widthDp = 360, heightDp = 800)
@Composable
private fun PreviewBackdropStatic() = LumePreviewCatalog.Render("backdrop", LumeThemeId.CREME, dark = false)

@Preview(name = "Fundo · círculos animados · Maré escuro", widthDp = 360, heightDp = 800)
@Composable
private fun PreviewBackdropMotion() = LumePreviewCatalog.Render("backdrop-motion", LumeThemeId.MARE, dark = true)

@Preview(name = "Principal · Lume e anéis animados · Maré escuro", widthDp = 360, heightDp = 800)
@Composable
private fun PreviewListenMotion() = LumePreviewCatalog.Render("listen-motion", LumeThemeId.MARE, dark = true)

@Preview(name = "Principal · capturando · Creme claro", widthDp = 360, heightDp = 800)
@Composable
private fun PreviewCapture() = LumePreviewCatalog.Render("capture", LumeThemeId.CREME, dark = false)

@Preview(name = "Principal · transcrevendo · Creme claro", widthDp = 360, heightDp = 800)
@Composable
private fun PreviewTranscribe() = LumePreviewCatalog.Render("transcribe", LumeThemeId.CREME, dark = false)

@Preview(name = "Principal · transcrevendo (hint) · Maré escuro", widthDp = 360, heightDp = 800)
@Composable
private fun PreviewTranscribeDark() = LumePreviewCatalog.Render("transcribe", LumeThemeId.MARE, dark = true)

@Preview(name = "Principal · fala transcrita no campo · Creme claro", widthDp = 360, heightDp = 800)
@Composable
private fun PreviewTranscribeText() = LumePreviewCatalog.Render("transcribe-text", LumeThemeId.CREME, dark = false)

@Preview(name = "Principal · fala transcrita no campo · Maré escuro", widthDp = 360, heightDp = 800)
@Composable
private fun PreviewTranscribeTextDark() = LumePreviewCatalog.Render("transcribe-text", LumeThemeId.MARE, dark = true)

@Preview(name = "Principal · pensando · Maré escuro", widthDp = 360, heightDp = 800)
@Composable
private fun PreviewThink() = LumePreviewCatalog.Render("think", LumeThemeId.MARE, dark = true)

@Preview(name = "Principal · falando · Floresta escuro", widthDp = 360, heightDp = 800)
@Composable
private fun PreviewSpeak() = LumePreviewCatalog.Render("speak", LumeThemeId.FLORESTA, dark = true)

@Preview(name = "Principal · pensando, Parar no composer · Creme claro", widthDp = 360, heightDp = 800)
@Composable
private fun PreviewThinkStop() = LumePreviewCatalog.Render("think", LumeThemeId.CREME, dark = false)

@Preview(name = "Principal · pensando, digitando (Enviar substitui) · Creme escuro", widthDp = 360, heightDp = 800)
@Composable
private fun PreviewThinkTyping() = LumePreviewCatalog.Render("think-typing", LumeThemeId.CREME, dark = true)

@Preview(name = "Principal · falando e já ouvindo · Creme claro", widthDp = 360, heightDp = 800)
@Composable
private fun PreviewSpeakListeningLight() = LumePreviewCatalog.Render("speak-listening", LumeThemeId.CREME, dark = false)

@Preview(name = "Principal · falando e já ouvindo · Creme escuro", widthDp = 360, heightDp = 800)
@Composable
private fun PreviewSpeakListeningDark() = LumePreviewCatalog.Render("speak-listening", LumeThemeId.CREME, dark = true)

@Preview(name = "Principal · falando e digitando, teclado aberto · Creme claro", widthDp = 360, heightDp = 800)
@Composable
private fun PreviewSpeakListeningTyping() = LumePreviewCatalog.Render("speak-listening-typing", LumeThemeId.CREME, dark = false)

@Preview(name = "Principal · ouvindo pelo microfone do composer · Creme claro", widthDp = 360, heightDp = 800)
@Composable
private fun PreviewCaptureChat() = LumePreviewCatalog.Render("capture-chat", LumeThemeId.CREME, dark = false)

@Preview(name = "Principal · erro · Creme claro", widthDp = 360, heightDp = 800)
@Composable
private fun PreviewError() = LumePreviewCatalog.Render("error", LumeThemeId.CREME, dark = false)

@Preview(name = "Principal · sem permissão · Creme claro", widthDp = 360, heightDp = 800)
@Composable
private fun PreviewDenied() = LumePreviewCatalog.Render("denied", LumeThemeId.CREME, dark = false)

@Preview(name = "Painel · escutando · Creme claro", widthDp = 360, heightDp = 800)
@Composable
private fun PreviewPanelListening() = LumePreviewCatalog.Render("panel-listening", LumeThemeId.CREME, dark = false)

@Preview(name = "Painel · pensando · Creme escuro", widthDp = 360, heightDp = 800)
@Composable
private fun PreviewPanelThinking() = LumePreviewCatalog.Render("panel-thinking", LumeThemeId.CREME, dark = true)

@Preview(name = "Painel · falando · Maré escuro", widthDp = 360, heightDp = 800)
@Composable
private fun PreviewPanelSpeaking() = LumePreviewCatalog.Render("panel-speaking", LumeThemeId.MARE, dark = true)

@Preview(name = "Painel · falando e já ouvindo (sem botões) · Maré escuro", widthDp = 360, heightDp = 800)
@Composable
private fun PreviewPanelSpeakingListening() = LumePreviewCatalog.Render("panel-speaking-listening", LumeThemeId.MARE, dark = true)

@Preview(name = "Painel · erro · Creme claro", widthDp = 360, heightDp = 800)
@Composable
private fun PreviewPanelError() = LumePreviewCatalog.Render("panel-error", LumeThemeId.CREME, dark = false)

@Preview(name = "Configurações · aparência · Creme claro", widthDp = 360, heightDp = 1200)
@Composable
private fun PreviewSettingsAppearance() = LumePreviewCatalog.Render("settings-appearance", LumeThemeId.CREME, dark = false)

@Preview(name = "Configurações · aparência · Maré escuro", widthDp = 360, heightDp = 1200)
@Composable
private fun PreviewSettingsAppearanceDark() = LumePreviewCatalog.Render("settings-appearance", LumeThemeId.MARE, dark = true)

@Preview(name = "Configurações · sistema · Creme claro", widthDp = 360, heightDp = 1200)
@Composable
private fun PreviewSettingsSystem() = LumePreviewCatalog.Render("settings-system", LumeThemeId.CREME, dark = false)

@Preview(name = "Configurações · voz · no aparelho · Creme claro", widthDp = 360, heightDp = 800)
@Composable
private fun PreviewSettingsVoiceDevice() = LumePreviewCatalog.Render("settings-voice-device", LumeThemeId.CREME, dark = false)

@Preview(name = "Configurações · voz · LiteLLM · Creme claro", widthDp = 360, heightDp = 1400)
@Composable
private fun PreviewSettingsVoiceLiteLlm() = LumePreviewCatalog.Render("settings-voice-litellm", LumeThemeId.CREME, dark = false)

@Preview(name = "Configurações · voz · LiteLLM · Maré escuro", widthDp = 360, heightDp = 1400)
@Composable
private fun PreviewSettingsVoiceLiteLlmDark() = LumePreviewCatalog.Render("settings-voice-litellm", LumeThemeId.MARE, dark = true)

@Preview(name = "Configurações · voz · personalizado + erro · Floresta escuro", widthDp = 360, heightDp = 1400)
@Composable
private fun PreviewSettingsVoiceCustom() = LumePreviewCatalog.Render("settings-voice-custom", LumeThemeId.FLORESTA, dark = true)

@Preview(name = "Configurações · conexão · Lavanda claro", widthDp = 360, heightDp = 1000)
@Composable
private fun PreviewSettingsConnection() = LumePreviewCatalog.Render("settings-connection", LumeThemeId.LAVANDA, dark = false)

@Preview(name = "Configurações · transcrição no aparelho · Creme claro", widthDp = 360, heightDp = 800)
@Composable
private fun PreviewSttDevice() = LumePreviewCatalog.Render("settings-stt-device", LumeThemeId.CREME, dark = false)

@Preview(name = "Configurações · transcrição no aparelho · Maré escuro", widthDp = 360, heightDp = 800)
@Composable
private fun PreviewSttDeviceDark() = LumePreviewCatalog.Render("settings-stt-device", LumeThemeId.MARE, dark = true)

@Preview(name = "Configurações · transcrição LiteLLM · Creme claro", widthDp = 360, heightDp = 800)
@Composable
private fun PreviewSttLiteLlm() = LumePreviewCatalog.Render("settings-stt-litellm", LumeThemeId.CREME, dark = false)

@Preview(name = "Configurações · transcrição LiteLLM · Maré escuro", widthDp = 360, heightDp = 800)
@Composable
private fun PreviewSttLiteLlmDark() = LumePreviewCatalog.Render("settings-stt-litellm", LumeThemeId.MARE, dark = true)

@Preview(name = "Configurações · transcrição testando · Creme claro", widthDp = 360, heightDp = 800)
@Composable
private fun PreviewSttTesting() = LumePreviewCatalog.Render("settings-stt-testing", LumeThemeId.CREME, dark = false)

@Preview(name = "Configurações · transcrição erro no teste · Maré escuro", widthDp = 360, heightDp = 800)
@Composable
private fun PreviewSttError() = LumePreviewCatalog.Render("settings-stt-error", LumeThemeId.MARE, dark = true)

@Preview(name = "Configurações · agente · padrão · Creme claro", widthDp = 360, heightDp = 1100)
@Composable
private fun PreviewAgentDefault() = LumePreviewCatalog.Render("settings-agent-default", LumeThemeId.CREME, dark = false)

@Preview(name = "Configurações · agente · padrão · Maré escuro", widthDp = 360, heightDp = 1100)
@Composable
private fun PreviewAgentDefaultDark() = LumePreviewCatalog.Render("settings-agent-default", LumeThemeId.MARE, dark = true)

@Preview(name = "Configurações · agente · perfis separados · Creme claro", widthDp = 360, heightDp = 1700)
@Composable
private fun PreviewAgentProfiles() = LumePreviewCatalog.Render("settings-agent-profiles", LumeThemeId.CREME, dark = false)

@Preview(name = "Configurações · agente · perfis separados · Floresta escuro", widthDp = 360, heightDp = 1700)
@Composable
private fun PreviewAgentProfilesDark() = LumePreviewCatalog.Render("settings-agent-profiles", LumeThemeId.FLORESTA, dark = true)

@Preview(name = "Configurações · agente · desligado · Lavanda claro", widthDp = 360, heightDp = 800)
@Composable
private fun PreviewAgentOff() = LumePreviewCatalog.Render("settings-agent-off", LumeThemeId.LAVANDA, dark = false)

// Fases 3/4 (ADR 0026): confirmação por voz, espera do desbloqueio e escrita bloqueada.

@Preview(name = "Principal · confirmando · Creme claro", widthDp = 360, heightDp = 800)
@Composable
private fun PreviewConfirm() = LumePreviewCatalog.Render("confirm", LumeThemeId.CREME, dark = false)

@Preview(name = "Painel · confirmando · Creme claro", widthDp = 360, heightDp = 800)
@Composable
private fun PreviewPanelConfirming() = LumePreviewCatalog.Render("panel-confirming", LumeThemeId.CREME, dark = false)

@Preview(name = "Painel · confirmando · Maré escuro", widthDp = 360, heightDp = 800)
@Composable
private fun PreviewPanelConfirmingDark() = LumePreviewCatalog.Render("panel-confirming", LumeThemeId.MARE, dark = true)

@Preview(name = "Painel · esperando o desbloqueio · Creme claro", widthDp = 360, heightDp = 800)
@Composable
private fun PreviewPanelAwaitingUnlock() = LumePreviewCatalog.Render("panel-awaiting-unlock", LumeThemeId.CREME, dark = false)

@Preview(name = "Painel · esperando o desbloqueio · Floresta escuro", widthDp = 360, heightDp = 800)
@Composable
private fun PreviewPanelAwaitingUnlockDark() = LumePreviewCatalog.Render("panel-awaiting-unlock", LumeThemeId.FLORESTA, dark = true)

@Preview(name = "Painel · pedido expirado · Lavanda claro", widthDp = 360, heightDp = 800)
@Composable
private fun PreviewPanelUnlockExpired() = LumePreviewCatalog.Render("panel-unlock-expired", LumeThemeId.LAVANDA, dark = false)

@Preview(name = "Configurações · agente · ações simples bloqueado · Creme claro", widthDp = 360, heightDp = 1100)
@Composable
private fun PreviewAgentLockedWrites() = LumePreviewCatalog.Render("settings-agent-locked-writes", LumeThemeId.CREME, dark = false)

// Issue #80 (ADR 0030): fala intermediária, cartão de ações e resposta final em itens separados.

@Preview(name = "Principal · agente concluído · Creme claro", widthDp = 360, heightDp = 800)
@Composable
private fun PreviewAgentDone() = LumePreviewCatalog.Render("agent-done", LumeThemeId.CREME, dark = false)

@Preview(name = "Principal · agente concluído · Maré escuro", widthDp = 360, heightDp = 800)
@Composable
private fun PreviewAgentDoneDark() = LumePreviewCatalog.Render("agent-done", LumeThemeId.MARE, dark = true)

@Preview(name = "Principal · agente executando · Creme claro", widthDp = 360, heightDp = 800)
@Composable
private fun PreviewAgentRunning() = LumePreviewCatalog.Render("agent-running", LumeThemeId.CREME, dark = false)

@Preview(name = "Principal · agente pesquisando · Floresta escuro", widthDp = 360, heightDp = 800)
@Composable
private fun PreviewAgentSearch() = LumePreviewCatalog.Render("agent-search", LumeThemeId.FLORESTA, dark = true)

@Preview(name = "Principal · confirmando · Maré escuro", widthDp = 360, heightDp = 800)
@Composable
private fun PreviewConfirmDark() = LumePreviewCatalog.Render("confirm", LumeThemeId.MARE, dark = true)

@Preview(name = "Painel · agente concluído · Creme claro", widthDp = 360, heightDp = 800)
@Composable
private fun PreviewPanelAgentDone() = LumePreviewCatalog.Render("panel-agent-done", LumeThemeId.CREME, dark = false)

@Preview(name = "Painel · agente concluído · Maré escuro", widthDp = 360, heightDp = 800)
@Composable
private fun PreviewPanelAgentDoneDark() = LumePreviewCatalog.Render("panel-agent-done", LumeThemeId.MARE, dark = true)

@Preview(name = "Design System · conversa agêntica · Creme claro", widthDp = 360, heightDp = 1000)
@Composable
private fun PreviewConversationGallery() = LumePreviewCatalog.Render("ds-conversation", LumeThemeId.CREME, dark = false)

@Preview(name = "Design System · conversa agêntica · Maré escuro", widthDp = 360, heightDp = 1000)
@Composable
private fun PreviewConversationGalleryDark() = LumePreviewCatalog.Render("ds-conversation", LumeThemeId.MARE, dark = true)

@Preview(name = "Design System · galeria · Creme claro", widthDp = 360, heightDp = 1000)
@Composable
private fun PreviewGallery() = LumePreviewCatalog.Render("ds-gallery", LumeThemeId.CREME, dark = false)

// Celular deitado (ADR 0032, issue #83): coluna do Lume (avisos abaixo) ao lado de conversa + campo.

@Preview(name = "Principal · falando · paisagem · Creme claro", widthDp = 800, heightDp = 360)
@Composable
private fun PreviewSpeakLandscape() = LumePreviewCatalog.Render("speak", LumeThemeId.CREME, dark = false)

@Preview(name = "Principal · ouvindo · paisagem · Maré escuro", widthDp = 800, heightDp = 360)
@Composable
private fun PreviewListenLandscapeDark() = LumePreviewCatalog.Render("listen", LumeThemeId.MARE, dark = true)

@Preview(name = "Principal · ouvindo com conversa (sem selo) · paisagem · Creme claro", widthDp = 800, heightDp = 360)
@Composable
private fun PreviewListenChatLandscape() = LumePreviewCatalog.Render("listen-chat", LumeThemeId.CREME, dark = false)

@Preview(name = "Principal · ouvindo com conversa (sem selo) · Creme claro", widthDp = 360, heightDp = 800)
@Composable
private fun PreviewListenChat() = LumePreviewCatalog.Render("listen-chat", LumeThemeId.CREME, dark = false)

// Teclado aberto (issue #83): a altura livre decide. 520 dp ≈ celular com teclado (esconde avisos e
// botões); 900 dp ≈ tablet com teclado (mantém).

@Preview(name = "Principal · digitando · celular (520 dp livres) · Creme claro", widthDp = 360, heightDp = 520)
@Composable
private fun PreviewTypingPhone() = LumePreviewCatalog.Render("listen-chat-typing", LumeThemeId.CREME, dark = false)

@Preview(name = "Principal · digitando · celular (520 dp livres) · Maré escuro", widthDp = 360, heightDp = 520)
@Composable
private fun PreviewTypingPhoneDark() = LumePreviewCatalog.Render("listen-chat-typing", LumeThemeId.MARE, dark = true)

@Preview(name = "Principal · digitando · tablet (900 dp livres) · Creme claro", widthDp = 800, heightDp = 900)
@Composable
private fun PreviewTypingTablet() = LumePreviewCatalog.Render("listen-chat-typing", LumeThemeId.CREME, dark = false)

@Preview(name = "Principal · digitando · tablet (900 dp livres) · Floresta escuro", widthDp = 800, heightDp = 900)
@Composable
private fun PreviewTypingTabletDark() = LumePreviewCatalog.Render("listen-chat-typing", LumeThemeId.FLORESTA, dark = true)
