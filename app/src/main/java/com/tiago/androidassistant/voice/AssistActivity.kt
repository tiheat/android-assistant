package com.tiago.androidassistant.voice

import android.app.KeyguardManager
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.Bundle
import android.os.PowerManager
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.result.ActivityResultLauncher
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import com.tiago.androidassistant.MainActivity
import com.tiago.androidassistant.R
import com.tiago.androidassistant.audio.AudioCapture
import com.tiago.androidassistant.core.isSessionActive
import com.tiago.androidassistant.core.isTurnActive
import com.tiago.androidassistant.ui.assistant.AssistantUiState
import com.tiago.androidassistant.ui.assistant.AssistantViewModel
import com.tiago.androidassistant.ui.assistant.MessageBubble
import com.tiago.androidassistant.ui.assistant.StatusPanel
import com.tiago.androidassistant.ui.theme.AndroidAssistantTheme
import kotlinx.coroutines.launch

/**
 * Superfície da invocação do assistente (botão/gesto do sistema, atalho da tela de
 * bloqueio). Painel inferior translúcido que aparece também sobre a tela de bloqueio e
 * acende a tela; ao abrir já captura o comando (sem "Hey Jarvis").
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

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        showOverLockScreen()
        permissions = registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
            if (AudioCapture.hasRecordPermission(this)) viewModel.invokeAssistant() else viewModel.onMicPermissionDenied()
        }
        setContent {
            AndroidAssistantTheme {
                val ui by viewModel.uiState.collectAsState()
                val since by viewModel.invocationStart.collectAsState()
                AssistPanel(
                    ui = ui,
                    since = since ?: Long.MAX_VALUE,
                    onTalkAgain = ::invoke,
                    onCancel = viewModel::cancelTurn,
                    onOpenApp = ::openApp,
                    onClose = ::close,
                )
            }
        }
        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                // Tela acesa só enquanto há sessão (ouvindo/pensando/falando); depois o
                // timeout normal da tela volta a valer.
                viewModel.uiState.collect { keepScreenOn(it.status.isSessionActive) }
            }
        }
        if (savedInstanceState == null) invoke()
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        invoke() // nova invocação com o painel aberto
    }

    override fun onStop() {
        super.onStop()
        if (isChangingConfigurations || openingApp) return
        // Saiu do painel (voltar/Home/outro app): solta a sessão da invocação. Tela apagada
        // pelo usuário não conta — a resposta em curso termina e a sessão se encerra sozinha.
        val interactive = getSystemService(PowerManager::class.java)?.isInteractive ?: true
        if (interactive) close()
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
        if (!isFinishing) finish()
    }

    /** O app completo (histórico, Configurações com a API key) só depois de desbloquear. */
    private fun openApp() {
        val keyguard = getSystemService(KeyguardManager::class.java)
        val launch = {
            startActivity(Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            finish()
        }
        if (keyguard?.isKeyguardLocked == true) {
            openingApp = true
            keyguard.requestDismissKeyguard(
                this,
                object : KeyguardManager.KeyguardDismissCallback() {
                    override fun onDismissSucceeded() = launch()
                    override fun onDismissCancelled() {
                        openingApp = false
                    }

                    override fun onDismissError() {
                        openingApp = false
                    }
                },
            )
        } else {
            launch()
        }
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

        fun intent(context: Context, source: String): Intent =
            Intent(context, AssistActivity::class.java).putExtra(EXTRA_SOURCE, source)
    }
}

@Composable
private fun AssistPanel(
    ui: AssistantUiState,
    since: Long,
    onTalkAgain: () -> Unit,
    onCancel: () -> Unit,
    onOpenApp: () -> Unit,
    onClose: () -> Unit,
) {
    val exchange = remember(ui.messages, since) { ui.messages.filter { it.id > since } }
    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(Color.Black.copy(alpha = 0.35f))
            .clickable(interactionSource = remember { MutableInteractionSource() }, indication = null, onClick = onClose),
        contentAlignment = Alignment.BottomCenter,
    ) {
        Surface(
            shape = MaterialTheme.shapes.extraLarge,
            tonalElevation = 6.dp,
            modifier = Modifier
                .fillMaxWidth()
                .padding(8.dp)
                .navigationBarsPadding()
                // Toque dentro do painel não fecha.
                .clickable(interactionSource = remember { MutableInteractionSource() }, indication = null) {},
        ) {
            Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                // Dicas da tela principal ("Iniciar escuta"…) não valem aqui.
                StatusPanel(status = ui.status, onRetry = onTalkAgain, showHints = false)
                ui.notice?.let {
                    Text(it, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.error)
                }
                if (exchange.isNotEmpty()) {
                    val listState = rememberLazyListState()
                    LaunchedEffect(exchange.size, exchange.lastOrNull()?.text?.length) {
                        listState.animateScrollToItem(exchange.lastIndex)
                    }
                    LazyColumn(
                        state = listState,
                        modifier = Modifier.heightIn(max = 320.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        items(exchange, key = { it.id }) { MessageBubble(it) }
                    }
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                    when {
                        ui.status.isTurnActive -> Button(onClick = onCancel, modifier = Modifier.weight(1f)) {
                            Text(stringResource(R.string.assistant_cancel))
                        }
                        // Sem sessão (ou depois de erro): nova invocação.
                        !ui.status.isSessionActive -> Button(onClick = onTalkAgain, modifier = Modifier.weight(1f)) {
                            Text(stringResource(R.string.assist_talk_again))
                        }
                        else -> Unit
                    }
                    OutlinedButton(onClick = onOpenApp, modifier = Modifier.weight(1f)) {
                        Text(stringResource(R.string.assist_open_app))
                    }
                    TextButton(onClick = onClose) { Text(stringResource(R.string.assist_close)) }
                }
            }
        }
    }
}
