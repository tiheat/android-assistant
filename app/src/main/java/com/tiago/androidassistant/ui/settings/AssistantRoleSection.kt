package com.tiago.androidassistant.ui.settings

import android.content.ActivityNotFoundException
import android.content.Intent
import android.content.res.Configuration
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.tiago.androidassistant.R
import com.tiago.androidassistant.ui.theme.AndroidAssistantTheme
import com.tiago.androidassistant.voice.AssistantRole
import com.tiago.androidassistant.voice.LegacyAssistantCleanup
import com.tiago.androidassistant.voice.RolePickerStep

/**
 * Mostra se o app é o assistente digital do Android e leva à escolha: primeiro o pedido
 * do RoleManager (se o sistema aceitar), senão os ajustes "Aplic. auxílio aparelho" /
 * "Apps padrão". O estado é relido ao voltar para a tela. Até o Android 11 o app não se
 * oferece como assistente (ver [AssistantRole.isSupported]) e a seção só explica isso.
 */
@Composable
fun AssistantRoleSection(modifier: Modifier = Modifier) {
    val context = LocalContext.current
    val supported = remember { AssistantRole.isSupported(context) }
    var isDefault by remember { mutableStateOf(AssistantRole.isDefault(context)) }

    val lifecycleOwner = LocalLifecycleOwner.current
    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) isDefault = AssistantRole.isDefault(context)
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    fun openSystemSettings() {
        for (step in AssistantRole.steps(context) - RolePickerStep.REQUEST_ROLE) {
            val intent = AssistantRole.intentFor(context, step) ?: continue
            try {
                context.startActivity(intent)
                return
            } catch (_: ActivityNotFoundException) {
                // tenta o próximo
            }
        }
    }

    val requestRole = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) {
        isDefault = AssistantRole.isDefault(context)
        // Diálogo recusado ou não suportado para este papel: escolha pelos ajustes.
        if (!isDefault) openSystemSettings()
    }

    fun choose() {
        val request = if (RolePickerStep.REQUEST_ROLE in AssistantRole.steps(context)) {
            AssistantRole.intentFor(context, RolePickerStep.REQUEST_ROLE)
        } else {
            null
        }
        if (request == null) return openSystemSettings()
        try {
            requestRole.launch(request)
        } catch (_: ActivityNotFoundException) {
            openSystemSettings()
        }
    }

    val state = when {
        !supported && LegacyAssistantCleanup.stubIsDefaultRecognizer(context) -> AssistantRoleState.UNSUPPORTED_STUB_RECOGNIZER
        !supported -> AssistantRoleState.UNSUPPORTED
        isDefault -> AssistantRoleState.DEFAULT
        else -> AssistantRoleState.NOT_DEFAULT
    }
    AssistantRoleCard(
        state = state,
        onAction = {
            if (state == AssistantRoleState.UNSUPPORTED_STUB_RECOGNIZER) {
                runCatching { context.startActivity(Intent(Settings.ACTION_VOICE_INPUT_SETTINGS)) }
            } else {
                choose()
            }
        },
        modifier = modifier,
    )
}

/** O que a seção mostra. */
enum class AssistantRoleState {
    DEFAULT,
    NOT_DEFAULT,

    /** Android ≤ 11: o app não se oferece como assistente (sem botão). */
    UNSUPPORTED,

    /** Android ≤ 11 com o stub ainda como reconhecedor padrão (sobra de versão antiga): leva à Entrada de voz. */
    UNSUPPORTED_STUB_RECOGNIZER,
}

@Composable
fun AssistantRoleCard(state: AssistantRoleState, onAction: () -> Unit, modifier: Modifier = Modifier) {
    Surface(
        color = MaterialTheme.colorScheme.surfaceVariant,
        shape = MaterialTheme.shapes.medium,
        modifier = modifier.fillMaxWidth(),
    ) {
        Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(stringResource(R.string.settings_assistant_role_title), style = MaterialTheme.typography.titleSmall)
            Text(
                stringResource(
                    when (state) {
                        AssistantRoleState.UNSUPPORTED -> R.string.settings_assistant_role_unsupported
                        AssistantRoleState.UNSUPPORTED_STUB_RECOGNIZER -> R.string.settings_assistant_role_stub_recognizer
                        AssistantRoleState.DEFAULT -> R.string.settings_assistant_role_on
                        AssistantRoleState.NOT_DEFAULT -> R.string.settings_assistant_role_off
                    },
                ),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            val button = when (state) {
                AssistantRoleState.UNSUPPORTED -> null
                AssistantRoleState.UNSUPPORTED_STUB_RECOGNIZER -> R.string.settings_assistant_role_voice_input_button
                else -> R.string.settings_assistant_role_button
            }
            if (button != null) OutlinedButton(onClick = onAction) { Text(stringResource(button)) }
        }
    }
}

@Preview(name = "Assistente padrão — é o assistente (12+)")
@Composable
private fun AssistantRoleDefaultPreview() = AndroidAssistantTheme { AssistantRoleCard(AssistantRoleState.DEFAULT, onAction = {}) }

@Preview(name = "Assistente padrão — não é o assistente (12+)")
@Composable
private fun AssistantRoleNotDefaultPreview() = AndroidAssistantTheme { AssistantRoleCard(AssistantRoleState.NOT_DEFAULT, onAction = {}) }

@Preview(name = "Assistente padrão — Android ≤ 11")
@Composable
private fun AssistantRoleUnsupportedPreview() = AndroidAssistantTheme { AssistantRoleCard(AssistantRoleState.UNSUPPORTED, onAction = {}) }

@Preview(name = "Assistente padrão — Android ≤ 11, stub ainda reconhecedor", uiMode = Configuration.UI_MODE_NIGHT_YES)
@Composable
private fun AssistantRoleStubPreview() = AndroidAssistantTheme(darkTheme = true) {
    AssistantRoleCard(AssistantRoleState.UNSUPPORTED_STUB_RECOGNIZER, onAction = {})
}
