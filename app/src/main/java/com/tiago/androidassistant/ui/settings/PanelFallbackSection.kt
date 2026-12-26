package com.tiago.androidassistant.ui.settings

import android.app.NotificationManager
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.os.Build
import android.provider.Settings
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
import androidx.core.net.toUri
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.tiago.androidassistant.R
import com.tiago.androidassistant.ui.designsystem.AppTheme
import com.tiago.androidassistant.ui.designsystem.LumeBadge
import com.tiago.androidassistant.ui.designsystem.LumeButton
import com.tiago.androidassistant.ui.designsystem.LumeButtonVariant
import com.tiago.androidassistant.ui.designsystem.LumeCard
import com.tiago.androidassistant.ui.designsystem.LumeDivider
import com.tiago.androidassistant.ui.designsystem.LumeIconTile
import com.tiago.androidassistant.ui.designsystem.LumeIcons
import com.tiago.androidassistant.ui.designsystem.LumeText
import com.tiago.androidassistant.ui.designsystem.LumeTone

/** Estado de uma permissão de fallback do painel. */
enum class FallbackState { ALLOWED, BLOCKED, NOT_APPLICABLE }

data class PanelFallbackStatus(val overlay: FallbackState, val fullScreen: FallbackState)

/**
 * Caminhos para o painel da wake word aparecer quando o app **não** é o assistente padrão
 * (ver `WakeSurfacePolicy`): "Aparecer sobre outros apps" só ajuda até o Android 14 (no 15+ a
 * isenção de abrir atividade em segundo plano exige janela sobreposta visível); a notificação em
 * tela cheia precisa de permissão do usuário a partir do Android 14.
 */
object PanelFallbackPolicy {
    fun status(sdk: Int, canDrawOverlays: Boolean, canUseFullScreenIntent: Boolean): PanelFallbackStatus = PanelFallbackStatus(
        overlay = when {
            sdk >= Build.VERSION_CODES.VANILLA_ICE_CREAM -> FallbackState.NOT_APPLICABLE
            canDrawOverlays -> FallbackState.ALLOWED
            else -> FallbackState.BLOCKED
        },
        fullScreen = when {
            sdk < Build.VERSION_CODES.UPSIDE_DOWN_CAKE -> FallbackState.ALLOWED
            canUseFullScreenIntent -> FallbackState.ALLOWED
            else -> FallbackState.BLOCKED
        },
    )

    fun read(context: Context): PanelFallbackStatus = status(
        sdk = Build.VERSION.SDK_INT,
        canDrawOverlays = Settings.canDrawOverlays(context),
        canUseFullScreenIntent = Build.VERSION.SDK_INT < Build.VERSION_CODES.UPSIDE_DOWN_CAKE ||
            context.getSystemService(NotificationManager::class.java)?.canUseFullScreenIntent() == true,
    )

    fun overlayIntent(context: Context): Intent =
        Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, "package:${context.packageName}".toUri())

    fun fullScreenIntent(context: Context): Intent =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            Intent(Settings.ACTION_MANAGE_APP_USE_FULL_SCREEN_INTENT, "package:${context.packageName}".toUri())
        } else {
            BatteryOptimization.appSettingsIntent(context)
        }
}

/** Estado das alternativas do painel, relido a cada volta à tela. */
@Composable
fun rememberPanelFallbackStatus(): PanelFallbackStatus {
    val context = LocalContext.current
    var status by remember { mutableStateOf(PanelFallbackPolicy.read(context)) }
    val owner = LocalLifecycleOwner.current
    DisposableEffect(owner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) status = PanelFallbackPolicy.read(context)
        }
        owner.lifecycle.addObserver(observer)
        onDispose { owner.lifecycle.removeObserver(observer) }
    }
    return status
}

/** Seção de Configurações com o estado e os atalhos; nada é pedido automaticamente. */
@Composable
fun PanelFallbackSection(modifier: Modifier = Modifier) {
    val context = LocalContext.current
    val status = rememberPanelFallbackStatus()
    fun open(intent: Intent) {
        try {
            context.startActivity(intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        } catch (_: ActivityNotFoundException) {
            runCatching { context.startActivity(BatteryOptimization.appSettingsIntent(context).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
        }
    }
    PanelFallbackCard(
        status = status,
        onOverlay = { open(PanelFallbackPolicy.overlayIntent(context)) },
        onFullScreen = { open(PanelFallbackPolicy.fullScreenIntent(context)) },
        modifier = modifier,
    )
}

/** Cartão sem estado (previews). */
@Composable
fun PanelFallbackCard(
    status: PanelFallbackStatus,
    onOverlay: () -> Unit,
    onFullScreen: () -> Unit,
    modifier: Modifier = Modifier,
) {
    LumeCard(modifier = modifier) {
        Row(verticalAlignment = Alignment.Top) {
            LumeIconTile(LumeIcons.Lock, LumeTone.TERTIARY)
            Spacer(Modifier.width(AppTheme.spacing.sm))
            Column(Modifier.weight(1f)) {
                LumeText(stringResource(R.string.settings_panel_fallback_title), AppTheme.typography.titleMedium)
                Spacer(Modifier.height(AppTheme.spacing.xxs))
                LumeText(stringResource(R.string.settings_panel_fallback_body), AppTheme.typography.bodySmall, color = AppTheme.colors.muted)
            }
        }
        Spacer(Modifier.height(AppTheme.spacing.md))
        FallbackRow(
            title = stringResource(R.string.settings_panel_fullscreen_title),
            state = status.fullScreen,
            description = stringResource(
                if (status.fullScreen == FallbackState.ALLOWED) R.string.settings_panel_fullscreen_on else R.string.settings_panel_fullscreen_off,
            ),
            action = stringResource(R.string.settings_panel_fullscreen_button),
            onAction = onFullScreen,
        )
        Spacer(Modifier.height(AppTheme.spacing.sm))
        LumeDivider()
        Spacer(Modifier.height(AppTheme.spacing.sm))
        FallbackRow(
            title = stringResource(R.string.settings_panel_overlay_title),
            state = status.overlay,
            description = stringResource(
                when (status.overlay) {
                    FallbackState.ALLOWED -> R.string.settings_panel_overlay_on
                    FallbackState.BLOCKED -> R.string.settings_panel_overlay_off
                    FallbackState.NOT_APPLICABLE -> R.string.settings_panel_overlay_unsupported
                },
            ),
            action = stringResource(R.string.settings_panel_overlay_button),
            onAction = onOverlay,
        )
    }
}

@Composable
private fun FallbackRow(title: String, state: FallbackState, description: String, action: String, onAction: () -> Unit) {
    Column {
        Row(verticalAlignment = Alignment.CenterVertically) {
            LumeText(title, AppTheme.typography.titleSmall, modifier = Modifier.weight(1f))
            LumeBadge(
                stringResource(
                    when (state) {
                        FallbackState.ALLOWED -> R.string.settings_status_allowed
                        FallbackState.BLOCKED -> R.string.settings_status_blocked
                        FallbackState.NOT_APPLICABLE -> R.string.settings_status_not_applicable
                    },
                ),
                when (state) {
                    FallbackState.ALLOWED -> LumeTone.SUCCESS
                    FallbackState.BLOCKED -> LumeTone.WARNING
                    FallbackState.NOT_APPLICABLE -> LumeTone.NEUTRAL
                },
                dot = true,
            )
        }
        Spacer(Modifier.height(AppTheme.spacing.xxs))
        LumeText(description, AppTheme.typography.bodySmall, color = AppTheme.colors.muted)
        if (state == FallbackState.BLOCKED) {
            Spacer(Modifier.height(AppTheme.spacing.sm))
            LumeButton(action, onAction, variant = LumeButtonVariant.SOFT, compact = true)
        }
    }
}
