package com.tiago.androidassistant.voice

import android.app.KeyguardManager
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.Bundle
import android.os.PowerManager
import android.util.Log
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.result.ActivityResultLauncher
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import com.tiago.androidassistant.AppContainer
import com.tiago.androidassistant.MainActivity
import com.tiago.androidassistant.R
import com.tiago.androidassistant.audio.AudioCapture
import com.tiago.androidassistant.core.AssistantState
import com.tiago.androidassistant.core.isTurnActive
import com.tiago.androidassistant.ui.AppThemeHost
import com.tiago.androidassistant.ui.assistant.AssistPanelPresentation
import com.tiago.androidassistant.ui.assistant.AssistantUiState
import com.tiago.androidassistant.ui.assistant.AssistantViewModel
import com.tiago.androidassistant.ui.assistant.AutoScrollToEnd
import com.tiago.androidassistant.ui.assistant.ConversationScroll
import com.tiago.androidassistant.ui.assistant.ConversationItem
import com.tiago.androidassistant.ui.assistant.PanelAction
import com.tiago.androidassistant.ui.assistant.PanelPhase
import com.tiago.androidassistant.ui.designsystem.AppTheme
import com.tiago.androidassistant.ui.designsystem.LumeActionRow
import com.tiago.androidassistant.ui.designsystem.LumeAssistSheet
import com.tiago.androidassistant.ui.designsystem.LumeButton
import com.tiago.androidassistant.ui.designsystem.LumeButtonVariant
import com.tiago.androidassistant.ui.designsystem.LumeHSpace
import com.tiago.androidassistant.ui.designsystem.LumeIcons
import com.tiago.androidassistant.ui.designsystem.LumeNote
import com.tiago.androidassistant.ui.designsystem.LumeNotice
import com.tiago.androidassistant.ui.designsystem.LumeOrb
import com.tiago.androidassistant.ui.designsystem.LumeStatusChip
import com.tiago.androidassistant.ui.designsystem.LumeText
import com.tiago.androidassistant.ui.designsystem.LumeTone
import com.tiago.androidassistant.ui.designsystem.LumeVSpace
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

/**
 * Superfície da invocação do assistente (botão/gesto do sistema, atalho da tela de
 * bloqueio) e das interações da wake word com o app fora da tela. Painel inferior
 * translúcido que aparece também sobre a tela de bloqueio e acende a tela. Invocado pelo
 * sistema, já captura o comando (sem "oi, Lume"); aberto pela wake word
 * ([SOURCE_WAKE]), só acompanha a interação que o "oi, Lume" iniciou.
 *
 * - Microfone: a sessão da invocação termina sozinha depois de uma interação; fechar o
 *   painel (voltar, Fechar, Home) também a encerra. A escuta contínua ligada pelo usuário
 *   não é afetada. Apagar a tela pelo botão de energia não corta a resposta em curso.
 * - Privacidade sobre a tela de bloqueio: só mostra a troca desta invocação; Configurações
 *   e o histórico ficam no app, que pede o desbloqueio ("Abrir app").
 */
class AssistActivity : ComponentActivity() {

    private val viewModel: AssistantViewModel by viewModels { AssistantViewModel.Factory }
    private lateinit var permissions: ActivityResultLauncher<Array<String>>
    private var openingApp = false

    /** Desbloqueio cancelado depois do swipe/Abrir: a folha volta. */
    private var openCancelled by mutableIntStateOf(0)

    /** O painel chegou a aparecer com a tela ligada (o usuário viu). */
    private var seenByUser = false

    /** Pedido de desbloqueio do sistema em curso (o bouncer pode parar a atividade). */
    private var unlockRequested = false

    /** Último pedido pendente para o qual o painel já pediu o desbloqueio (um pedido por id). */
    private var unlockRequestedFor = 0L

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // Recriada (rotação): o pedido de desbloqueio já feito não é refeito (ADR 0032).
        savedInstanceState?.let {
            seenByUser = it.getBoolean(STATE_SEEN_BY_USER)
            unlockRequestedFor = it.getLong(STATE_UNLOCK_REQUESTED_FOR)
        }
        showOverLockScreen()
        permissions = registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
            if (AudioCapture.hasRecordPermission(this)) viewModel.invokeAssistant() else viewModel.onMicPermissionDenied()
        }
        setContent {
            AppThemeHost(AppContainer.get(this).settingsRepository.appearance) {
                val ui by viewModel.uiState.collectAsState()
                val since by viewModel.invocationStart.collectAsState()
                AssistPanel(
                    ui = ui,
                    since = since ?: Long.MAX_VALUE,
                    onDismissStart = {
                        // Fechar / toque fora: para a fala e cancela o turno já no início da animação.
                        viewModel.cancelTurn()
                        viewModel.endInvocation()
                    },
                    onDismissed = ::close,
                    onOpen = ::openApp,
                    resetKey = openCancelled,
                )
            }
        }
        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                // Tela acesa só durante uma interação (e o preparo de uma invocação). Com a
                // escuta sempre ligada a sessão nunca acaba: isSessionActive manteria a tela
                // acesa para sempre.
                viewModel.uiState.collect { keepScreenOn(it.status.isTurnActive || it.status == AssistantState.SpeakingListening || it.status is AssistantState.Preparing) }
            }
        }
        lifecycleScope.launch {
            // Pedido que exige desbloqueio (ADR 0026): com o painel na frente, pede o desbloqueio
            // do sistema; sem painel, o ACTION_USER_PRESENT é o caminho reserva.
            repeatOnLifecycle(Lifecycle.State.RESUMED) {
                viewModel.pendingUnlock.collect { pending ->
                    if (pending != null && pending.id != unlockRequestedFor) {
                        unlockRequestedFor = pending.id
                        requestUnlock()
                    }
                }
            }
        }
        if (savedInstanceState == null) handle(intent)
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putBoolean(STATE_SEEN_BY_USER, seenByUser)
        outState.putLong(STATE_UNLOCK_REQUESTED_FOR, unlockRequestedFor)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handle(intent) // nova invocação/wake com o painel aberto
    }

    private fun handle(intent: Intent) {
        WakePanelNotification.cancel(this)
        val keyguard = getSystemService(KeyguardManager::class.java)
        val power = getSystemService(PowerManager::class.java)
        Log.i(
            "AssistantVoice",
            "Painel: origem=${intent.getStringExtra(EXTRA_SOURCE)} tela ligada=${power?.isInteractive} " +
                "bloqueado=${keyguard?.isKeyguardLocked}",
        )
        if (intent.getStringExtra(EXTRA_SOURCE) == SOURCE_WAKE) viewModel.attachToWakeTurn() else invoke()
    }

    override fun onStart() {
        super.onStart()
        AppVisibility.onStart()
    }

    override fun onResume() {
        super.onResume()
        val interactive = getSystemService(PowerManager::class.java)?.isInteractive ?: true
        if (interactive) seenByUser = true
        Log.i("AssistantVoice", "Painel visível (resumed, tela ligada=$interactive)")
        ScreenWaker.release() // ON_AFTER_RELEASE: a tela segue no timeout normal
    }

    override fun onStop() {
        super.onStop()
        AppVisibility.onStop()
        if (isChangingConfigurations || openingApp || unlockRequested) return
        // Saiu do painel (voltar/Home/outro app): solta a sessão da invocação.
        val interactive = getSystemService(PowerManager::class.java)?.isInteractive ?: true
        if (interactive) {
            close()
            return
        }
        // Aberto com a tela apagada (wake word com o aparelho bloqueado): o sistema cria,
        // para e só depois retoma a atividade quando a tela acende. Esse stop não é o
        // usuário apagando a tela; fechar aqui sumia com o painel logo depois de aparecer.
        if (!seenByUser) {
            Log.i("AssistantVoice", "Painel parado antes de aparecer (tela apagada): mantém")
            return
        }
        // O usuário apagou a tela: a resposta em curso termina; depois o painel sai, para não
        // reaparecer sobre a tela de bloqueio quando ele ligar a tela de novo.
        lifecycleScope.launch {
            viewModel.turnActive.first { !it }
            if (!lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED)) close()
        }
    }

    private fun invoke() {
        if (AudioCapture.hasRecordPermission(this)) {
            viewModel.invokeAssistant()
        } else {
            // Só o microfone; notificações são pedidas no app.
            permissions.launch(arrayOf(android.Manifest.permission.RECORD_AUDIO))
        }
    }

    private fun close() {
        viewModel.endInvocation()
        if (!isFinishing) {
            finish()
            @Suppress("DEPRECATION")
            overridePendingTransition(0, 0)
        }
    }

    /**
     * Abrir (botão ou swipe up): encerra a invocação, cancela o turno e para a fala, depois abre o
     * app. O app completo (histórico, Configurações com a API key) só depois de desbloquear.
     */
    private fun openApp() {
        viewModel.cancelTurn()
        val keyguard = getSystemService(KeyguardManager::class.java)
        val launch = {
            viewModel.endInvocation()
            startActivity(
                Intent(this, MainActivity::class.java)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                    .putExtra(MainActivity.EXTRA_FROM_PANEL, true),
            )
            // A entrada do app é animada pela própria MainActivity (LumeAppEnter).
            @Suppress("DEPRECATION")
            overridePendingTransition(0, 0)
            finish()
        }
        openingApp = true
        if (keyguard?.isKeyguardLocked == true) {
            keyguard.requestDismissKeyguard(
                this,
                object : KeyguardManager.KeyguardDismissCallback() {
                    override fun onDismissSucceeded() = launch()
                    override fun onDismissCancelled() {
                        openingApp = false
                        openCancelled++
                    }

                    override fun onDismissError() {
                        openingApp = false
                        openCancelled++
                    }
                },
            )
        } else {
            launch()
        }
    }

    /** Bouncer do sistema (PIN/biometria) para o pedido pendente; o resultado vai ao controlador. */
    private fun requestUnlock() {
        val keyguard = getSystemService(KeyguardManager::class.java)
        if (keyguard?.isKeyguardLocked != true) {
            // Já sem bloqueio na frente: o controlador confere o estado real antes de retomar.
            viewModel.onUnlockSucceeded()
            return
        }
        unlockRequested = true
        Log.i("AssistantVoice", "Painel: pedindo desbloqueio para o pedido pendente")
        keyguard.requestDismissKeyguard(
            this,
            object : KeyguardManager.KeyguardDismissCallback() {
                override fun onDismissSucceeded() {
                    unlockRequested = false
                    viewModel.onUnlockSucceeded()
                }

                override fun onDismissCancelled() {
                    unlockRequested = false
                    viewModel.onUnlockCancelled()
                }

                override fun onDismissError() {
                    unlockRequested = false
                    Log.i("AssistantVoice", "Painel: desbloqueio com erro")
                    viewModel.onUnlockCancelled()
                }
            },
        )
    }

    private fun showOverLockScreen() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O_MR1) {
            setShowWhenLocked(true)
            setTurnScreenOn(true)
        } else {
            @Suppress("DEPRECATION")
            window.addFlags(WindowManager.LayoutParams.FLAG_SHOW_WHEN_LOCKED or WindowManager.LayoutParams.FLAG_TURN_SCREEN_ON)
        }
    }

    private fun keepScreenOn(on: Boolean) {
        if (on) {
            window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        } else {
            window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        }
    }

    companion object {
        const val EXTRA_SOURCE = "com.tiago.androidassistant.extra.ASSIST_SOURCE"
        const val SOURCE_SYSTEM = "system"
        const val SOURCE_KEYGUARD = "keyguard"

        /** Aberto pela detecção de "oi, Lume" (a interação já começou no controlador). */
        const val SOURCE_WAKE = "wake"

        private const val STATE_SEEN_BY_USER = "seen_by_user"
        private const val STATE_UNLOCK_REQUESTED_FOR = "unlock_requested_for"

        fun intent(context: Context, source: String): Intent =
            Intent(context, AssistActivity::class.java).putExtra(EXTRA_SOURCE, source)
    }
}

/**
 * Painel Lume v2: só a troca desta invocação (privacidade sobre a tela de bloqueio), carinha no
 * estado atual e somente "Abrir" (primário) e "Fechar" (mute). Toque fora = Fechar; arrastar
 * para cima = Abrir. Sem "Cancelar", "Falar de novo" ou retry no erro.
 */
@Composable
internal fun AssistPanel(
    ui: AssistantUiState,
    since: Long,
    onDismissStart: () -> Unit,
    onDismissed: () -> Unit,
    onOpen: () -> Unit,
    resetKey: Int = 0,
) {
    val exchange = remember(ui.messages, since) { AssistPanelPresentation.exchange(ui.messages, since) }
    val phase = AssistPanelPresentation.phase(ui.status, ui.notice, ui.micPermissionDenied)
    val header = AssistPanelPresentation.header(phase, ui.status, ui.micPermissionDenied, ui.awaitingUnlock)
    var closeSignal by remember { mutableIntStateOf(0) }
    var openSignal by remember { mutableIntStateOf(0) }
    LumeAssistSheet(
        closeLabel = stringResource(R.string.assist_scrim_close),
        openLabel = stringResource(R.string.assist_open_description),
        dragHint = stringResource(R.string.assist_drag_hint),
        releaseHint = stringResource(R.string.assist_drag_release),
        onDismissStart = onDismissStart,
        onDismissed = onDismissed,
        onOpen = onOpen,
        closeSignal = closeSignal,
        openSignal = openSignal,
        resetKey = resetKey,
        header = {
            Row(verticalAlignment = Alignment.CenterVertically) {
                LumeOrb(header.orb, AppTheme.sizes.orbPanel, ringed = false, ears = header.ears)
                LumeHSpace(AppTheme.spacing.sm)
                Column(
                    Modifier
                        .weight(1f)
                        .semantics(mergeDescendants = true) { liveRegion = LiveRegionMode.Polite },
                ) {
                    LumeStatusChip(stringResource(header.chip), waves = header.waves, wavesMoving = header.wavesMoving)
                    LumeVSpace(AppTheme.spacing.xxs)
                    LumeText(stringResource(header.hint), AppTheme.typography.bodySmall, color = AppTheme.colors.muted)
                }
            }
        },
        content = {
            if (exchange.isNotEmpty()) {
                val listState = rememberLazyListState()
                AutoScrollToEnd(listState, exchange.size, ConversationScroll.progress(exchange.lastOrNull()))
                LazyColumn(
                    state = listState,
                    modifier = Modifier.heightIn(max = AppTheme.sizes.panelMaxMessages),
                    verticalArrangement = Arrangement.spacedBy(AppTheme.spacing.sm),
                ) {
                    items(exchange, key = { it.id }) { ConversationItem(it) }
                }
                LumeVSpace(AppTheme.spacing.sm)
            }
            when (phase) {
                PanelPhase.ERROR -> if (ui.micPermissionDenied) {
                    LumeNotice(
                        title = stringResource(R.string.assistant_title_denied),
                        text = stringResource(R.string.assistant_hint_denied),
                        tone = LumeTone.ERROR,
                        icon = LumeIcons.MicOff,
                    )
                } else {
                    // Sobre a tela bloqueada só a mensagem aprovada; o detalhe técnico fica no app.
                    LumeNotice(
                        title = stringResource(R.string.assist_error_title),
                        text = stringResource(R.string.assist_error_body),
                        tone = LumeTone.ERROR,
                    )
                }
                PanelPhase.LISTENING -> when {
                    ui.status is AssistantState.Confirming -> LumeNote(stringResource(R.string.assist_note_confirming), icon = LumeIcons.Mic)
                    ui.status is AssistantState.Capturing -> LumeNote(stringResource(R.string.assist_note_privacy_capture), icon = LumeIcons.Lock)
                    ui.awaitingUnlock -> LumeNote(stringResource(R.string.assist_note_awaiting_unlock), icon = LumeIcons.Lock)
                    else -> AssistPanelPresentation.unlockNote(ui.notice)?.let { LumeNote(stringResource(it), icon = LumeIcons.Lock) }
                }
                PanelPhase.TRANSCRIBING -> LumeNote(stringResource(R.string.assist_note_privacy_transcribe), icon = LumeIcons.Lock)
                PanelPhase.SPEAKING -> LumeNote(stringResource(R.string.assist_note_speaking), icon = LumeIcons.Headphones)
                PanelPhase.THINKING -> Unit
            }
        },
        actions = {
            LumeActionRow {
                for (action in AssistPanelPresentation.actions) {
                    when (action) {
                        PanelAction.OPEN -> LumeButton(
                            stringResource(R.string.assist_open_app),
                            onClick = { openSignal++ },
                            compact = true,
                            modifier = Modifier.weight(1.55f),
                        )
                        PanelAction.CLOSE -> LumeButton(
                            stringResource(R.string.assist_close),
                            onClick = { closeSignal++ },
                            variant = LumeButtonVariant.MUTE,
                            compact = true,
                            modifier = Modifier.weight(1f),
                        )
                    }
                }
            }
        },
    )
}
