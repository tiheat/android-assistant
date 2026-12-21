package com.tiago.androidassistant.ui.assistant

import android.content.Intent
import android.net.Uri
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.runtime.collectAsState
import androidx.lifecycle.viewmodel.compose.viewModel
import com.tiago.androidassistant.R
import com.tiago.androidassistant.audio.AudioCapture
import com.tiago.androidassistant.core.AssistantState
import com.tiago.androidassistant.core.ConversationMessage
import com.tiago.androidassistant.core.MessageRole
import com.tiago.androidassistant.core.MessageStatus
import com.tiago.androidassistant.core.isSessionActive
import com.tiago.androidassistant.core.isTurnActive
import com.tiago.androidassistant.service.AssistantService
import com.tiago.androidassistant.ui.settings.BatteryOptimization
import com.tiago.androidassistant.ui.settings.rememberIgnoringBatteryOptimizations

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AssistantScreen(
    onOpenSettings: () -> Unit,
    modifier: Modifier = Modifier,
    viewModel: AssistantViewModel = viewModel(factory = AssistantViewModel.Factory),
) {
    val context = LocalContext.current
    val ui by viewModel.uiState.collectAsState()

    // Pedido de permissão em curso foi para ligar o modo sempre ouvindo (não só a escuta).
    var pendingAlways by rememberSaveable { mutableStateOf(false) }
    val permissions = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions(),
    ) {
        // POST_NOTIFICATIONS é opcional (só esconde a notificação); o microfone não.
        when {
            !AudioCapture.hasRecordPermission(context) -> viewModel.onMicPermissionDenied()
            pendingAlways -> viewModel.setAlwaysListening(true)
            else -> viewModel.startListening()
        }
        pendingAlways = false
    }

    fun withPermissions(always: Boolean, action: () -> Unit) {
        val missing = AssistantService.missingPermissions(context)
        if (missing.isEmpty()) {
            action()
        } else {
            pendingAlways = always
            permissions.launch(missing.toTypedArray())
        }
    }

    fun startListening() = withPermissions(always = false) { viewModel.startListening() }

    fun setAlwaysListening(enabled: Boolean) {
        if (enabled) withPermissions(always = true) { viewModel.setAlwaysListening(true) } else viewModel.setAlwaysListening(false)
    }

    val ignoringBattery = rememberIgnoringBatteryOptimizations()

    fun openAppSettings() {
        context.startActivity(
            Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", context.packageName, null))
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
        )
    }

    Scaffold(
        modifier = modifier.fillMaxSize(),
        topBar = {
            TopAppBar(
                title = { Text(stringResource(R.string.assistant_title)) },
                actions = {
                    if (ui.messages.isNotEmpty()) {
                        TextButton(onClick = viewModel::clearConversation) {
                            Text(stringResource(R.string.assistant_clear))
                        }
                    }
                    IconButton(onClick = onOpenSettings) {
                        Icon(
                            imageVector = Icons.Filled.Settings,
                            contentDescription = stringResource(R.string.action_open_settings),
                        )
                    }
                },
            )
        },
    ) { innerPadding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
                .imePadding(),
        ) {
            StatusPanel(
                status = ui.status,
                onRetry = ::startListening,
                modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
            )

            AlwaysListeningRow(
                enabled = ui.alwaysListening,
                onChange = ::setAlwaysListening,
                modifier = Modifier.padding(horizontal = 16.dp),
            )

            if (ui.alwaysListening && !ignoringBattery) {
                Banner(
                    text = stringResource(R.string.assistant_battery_warning),
                    action = stringResource(R.string.assistant_battery_allow),
                    onAction = { BatteryOptimization.requestExemption(context) },
                )
            }

            if (ui.configured == false) {
                Banner(
                    text = stringResource(R.string.assistant_error_not_configured),
                    action = stringResource(R.string.assistant_open_settings),
                    onAction = onOpenSettings,
                )
            }

            ui.notice?.let { notice ->
                Banner(
                    text = notice,
                    action = stringResource(
                        if (ui.micPermissionDenied) R.string.assistant_open_app_settings else R.string.assistant_dismiss,
                    ),
                    onAction = {
                        if (ui.micPermissionDenied) openAppSettings()
                        viewModel.dismissNotice()
                    },
                    isError = true,
                )
            }

            Conversation(messages = ui.messages, modifier = Modifier.weight(1f))

            Controls(
                status = ui.status,
                onStart = ::startListening,
                onStop = viewModel::stopListening,
                onCancel = viewModel::cancelTurn,
                onSend = viewModel::sendText,
            )
        }
    }
}

private data class StatusLook(val label: Int, val hint: Int?, val color: Color)

@Composable
private fun statusLook(status: AssistantState): StatusLook {
    val scheme = MaterialTheme.colorScheme
    return when (status) {
        AssistantState.Stopped -> StatusLook(R.string.assistant_status_stopped, R.string.assistant_hint_stopped, scheme.outline)
        is AssistantState.Preparing -> StatusLook(
            if (status.progress != null) R.string.assistant_status_downloading else R.string.assistant_status_loading,
            R.string.assistant_hint_preparing,
            scheme.tertiary,
        )
        AssistantState.Listening -> StatusLook(R.string.assistant_status_listening, R.string.assistant_hint_listening, scheme.primary)
        is AssistantState.Capturing -> StatusLook(
            R.string.assistant_status_capturing,
            if (status.speechDetected) R.string.assistant_hint_capturing_speech else R.string.assistant_hint_capturing,
            Color(0xFF2E7D32),
        )
        AssistantState.Transcribing -> StatusLook(R.string.assistant_status_transcribing, null, scheme.secondary)
        AssistantState.Thinking -> StatusLook(R.string.assistant_status_thinking, null, scheme.secondary)
        AssistantState.Speaking -> StatusLook(R.string.assistant_status_speaking, R.string.assistant_hint_speaking, scheme.primary)
        is AssistantState.Error -> StatusLook(R.string.assistant_status_error, null, scheme.error)
    }
}

@Composable
internal fun StatusPanel(
    status: AssistantState,
    onRetry: () -> Unit,
    modifier: Modifier = Modifier,
    showHints: Boolean = true,
) {
    val look = statusLook(status)
    Surface(
        color = MaterialTheme.colorScheme.surfaceVariant,
        shape = MaterialTheme.shapes.medium,
        modifier = modifier.fillMaxWidth(),
    ) {
        Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(
                    modifier = Modifier
                        .size(12.dp)
                        .background(look.color, CircleShape),
                )
                Spacer(Modifier.width(10.dp))
                val label = stringResource(look.label)
                Text(
                    text = if (status is AssistantState.Preparing && status.progress != null) {
                        "$label ${(status.progress * 100).toInt()}%"
                    } else {
                        label
                    },
                    style = MaterialTheme.typography.titleMedium,
                )
            }
            when (status) {
                is AssistantState.Preparing -> {
                    val progress = status.progress
                    if (progress != null) {
                        LinearProgressIndicator(progress = { progress }, modifier = Modifier.fillMaxWidth())
                    } else {
                        LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                    }
                }
                AssistantState.Transcribing, AssistantState.Thinking ->
                    LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                else -> Unit
            }
            if (status is AssistantState.Error) {
                Text(status.message, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.error)
                OutlinedButton(onClick = onRetry) { Text(stringResource(R.string.assistant_retry)) }
            } else if (showHints) {
                look.hint?.let {
                    Text(
                        stringResource(it),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        }
    }
}

@Composable
private fun Banner(text: String, action: String, onAction: () -> Unit, isError: Boolean = false) {
    Surface(
        color = if (isError) MaterialTheme.colorScheme.errorContainer else MaterialTheme.colorScheme.secondaryContainer,
        shape = MaterialTheme.shapes.small,
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 4.dp),
    ) {
        Row(
            modifier = Modifier.padding(start = 12.dp, end = 4.dp, top = 4.dp, bottom = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(text, style = MaterialTheme.typography.bodySmall, modifier = Modifier.weight(1f))
            TextButton(onClick = onAction) { Text(action) }
        }
    }
}

@Composable
private fun Conversation(messages: List<ConversationMessage>, modifier: Modifier = Modifier) {
    val listState = rememberLazyListState()
    LaunchedEffect(messages.size, messages.lastOrNull()?.text?.length) {
        if (messages.isNotEmpty()) listState.animateScrollToItem(messages.lastIndex)
    }
    if (messages.isEmpty()) {
        Box(modifier = modifier.fillMaxWidth().padding(24.dp), contentAlignment = Alignment.Center) {
            Text(
                text = stringResource(R.string.assistant_empty),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center,
            )
        }
        return
    }
    LazyColumn(
        state = listState,
        modifier = modifier.fillMaxWidth(),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        items(messages, key = { it.id }) { MessageBubble(it) }
    }
}

@Composable
internal fun MessageBubble(message: ConversationMessage) {
    val isUser = message.role == MessageRole.USER
    Column(
        modifier = Modifier.fillMaxWidth(),
        horizontalAlignment = if (isUser) Alignment.End else Alignment.Start,
    ) {
        Text(
            text = stringResource(if (isUser) R.string.assistant_role_user else R.string.assistant_role_assistant),
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Surface(
            color = if (isUser) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surfaceVariant,
            shape = MaterialTheme.shapes.medium,
            modifier = Modifier.padding(top = 2.dp),
        ) {
            Text(
                text = message.text.ifEmpty { "…" },
                style = MaterialTheme.typography.bodyMedium,
                modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
            )
        }
        when (message.status) {
            MessageStatus.INTERRUPTED -> R.string.assistant_message_interrupted
            MessageStatus.FAILED -> R.string.assistant_message_failed
            else -> null
        }?.let {
            Text(
                stringResource(it),
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

@Composable
private fun AlwaysListeningRow(enabled: Boolean, onChange: (Boolean) -> Unit, modifier: Modifier = Modifier) {
    Row(
        modifier = modifier
            .fillMaxWidth()
            .padding(vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(stringResource(R.string.assistant_always_title), style = MaterialTheme.typography.titleSmall)
            Text(
                stringResource(if (enabled) R.string.assistant_always_on else R.string.assistant_always_off),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        Spacer(Modifier.width(12.dp))
        Switch(checked = enabled, onCheckedChange = onChange)
    }
}

@Composable
private fun Controls(
    status: AssistantState,
    onStart: () -> Unit,
    onStop: () -> Unit,
    onCancel: () -> Unit,
    onSend: (String) -> Unit,
) {
    var input by rememberSaveable { mutableStateOf("") }
    // Texto aceito sem sessão (só na tela) ou com a sessão esperando a wake word (com voz).
    val canSend = status == AssistantState.Stopped || status == AssistantState.Listening ||
        status is AssistantState.Error
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 12.dp, vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
            OutlinedTextField(
                value = input,
                onValueChange = { input = it },
                placeholder = { Text(stringResource(R.string.assistant_input_hint)) },
                maxLines = 4,
                modifier = Modifier.weight(1f),
            )
            Button(
                onClick = {
                    onSend(input)
                    input = ""
                },
                enabled = canSend && input.isNotBlank(),
            ) { Text(stringResource(R.string.assistant_send)) }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            if (status.isSessionActive) {
                Button(
                    onClick = onStop,
                    colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.error),
                    modifier = Modifier.weight(1f),
                ) { Text(stringResource(R.string.assistant_stop_listening)) }
            } else {
                Button(onClick = onStart, modifier = Modifier.weight(1f)) {
                    Text(stringResource(R.string.assistant_start_listening))
                }
            }
            if (status.isTurnActive) {
                OutlinedButton(onClick = onCancel, modifier = Modifier.weight(1f)) {
                    Text(stringResource(R.string.assistant_cancel))
                }
            }
        }
    }
}
