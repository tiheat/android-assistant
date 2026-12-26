package com.tiago.androidassistant.ui.settings

import android.content.ActivityNotFoundException
import android.content.Intent
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.tooling.preview.Preview
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.tiago.androidassistant.R
import com.tiago.androidassistant.ui.designsystem.AppTheme
import com.tiago.androidassistant.ui.designsystem.LumeBadge
import com.tiago.androidassistant.ui.designsystem.LumeButton
import com.tiago.androidassistant.ui.designsystem.LumeButtonVariant
import com.tiago.androidassistant.ui.designsystem.LumeCard
import com.tiago.androidassistant.ui.designsystem.LumeIconTile
import com.tiago.androidassistant.ui.designsystem.LumeIcons
import com.tiago.androidassistant.ui.designsystem.LumeText
import com.tiago.androidassistant.ui.designsystem.LumeTheme
import com.tiago.androidassistant.ui.designsystem.LumeTone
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

/** O app é o assistente digital? Relido a cada volta à tela (resumo do hub, issue #86). */
@Composable
fun rememberIsDefaultAssistant(): Boolean {
    val context = LocalContext.current
    var isDefault by remember { mutableStateOf(AssistantRole.isDefault(context)) }
    val owner = LocalLifecycleOwner.current
    DisposableEffect(owner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) isDefault = AssistantRole.isDefault(context)
        }
        owner.lifecycle.addObserver(observer)
        onDispose { owner.lifecycle.removeObserver(observer) }
    }
    return isDefault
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

/** Cartão "Assistente padrão do Android" do Lume (sem estado, para previews). */
@Composable
fun AssistantRoleCard(state: AssistantRoleState, onAction: () -> Unit, modifier: Modifier = Modifier) {
    val active = state == AssistantRoleState.DEFAULT
    LumeCard(modifier = modifier) {
        Row(verticalAlignment = Alignment.Top) {
            LumeIconTile(LumeIcons.Sparkle, LumeTone.PRIMARY)
            Spacer(Modifier.width(AppTheme.spacing.sm))
            Column(Modifier.weight(1f)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    LumeText(
                        stringResource(R.string.settings_assistant_role_title),
                        AppTheme.typography.titleMedium,
                        modifier = Modifier.weight(1f),
                    )
                    Spacer(Modifier.width(AppTheme.spacing.xs))
                    LumeBadge(
                        stringResource(if (active) R.string.settings_assistant_role_active else R.string.settings_assistant_role_inactive),
                        if (active) LumeTone.SUCCESS else LumeTone.NEUTRAL,
                        dot = true,
                    )
                }
                Spacer(Modifier.height(AppTheme.spacing.xxs))
                LumeText(
                    stringResource(
                        when (state) {
                            AssistantRoleState.UNSUPPORTED -> R.string.settings_assistant_role_unsupported
                            AssistantRoleState.UNSUPPORTED_STUB_RECOGNIZER -> R.string.settings_assistant_role_stub_recognizer
                            AssistantRoleState.DEFAULT -> R.string.settings_assistant_role_on
                            AssistantRoleState.NOT_DEFAULT -> R.string.settings_assistant_role_off
                        },
                    ),
                    AppTheme.typography.bodySmall,
                    color = AppTheme.colors.muted,
                )
            }
        }
        val button = when (state) {
            AssistantRoleState.UNSUPPORTED -> null
            AssistantRoleState.UNSUPPORTED_STUB_RECOGNIZER -> R.string.settings_assistant_role_voice_input_button
            else -> R.string.settings_assistant_role_button
        }
        if (button != null) {
            Spacer(Modifier.height(AppTheme.spacing.md))
            LumeButton(stringResource(button), onAction, variant = LumeButtonVariant.WARM, compact = true)
        }
    }
}

@Preview(name = "Assistente padrão — é o assistente (12+)")
@Composable
private fun AssistantRoleDefaultPreview() = LumeTheme(isDarkOverride = false, reducedMotion = true) {
    AssistantRoleCard(AssistantRoleState.DEFAULT, onAction = {})
}

@Preview(name = "Assistente padrão — não é o assistente (12+)")
@Composable
private fun AssistantRoleNotDefaultPreview() = LumeTheme(isDarkOverride = false, reducedMotion = true) {
    AssistantRoleCard(AssistantRoleState.NOT_DEFAULT, onAction = {})
}

@Preview(name = "Assistente padrão — Android ≤ 11")
@Composable
private fun AssistantRoleUnsupportedPreview() = LumeTheme(isDarkOverride = false, reducedMotion = true) {
    AssistantRoleCard(AssistantRoleState.UNSUPPORTED, onAction = {})
}

@Preview(name = "Assistente padrão — Android ≤ 11, stub ainda reconhecedor · escuro")
@Composable
private fun AssistantRoleStubPreview() = LumeTheme(isDarkOverride = true, reducedMotion = true) {
    AssistantRoleCard(AssistantRoleState.UNSUPPORTED_STUB_RECOGNIZER, onAction = {})
}
