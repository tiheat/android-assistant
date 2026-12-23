package com.tiago.androidassistant.ui.settings

import android.annotation.SuppressLint
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.PowerManager
import android.provider.Settings
import androidx.core.net.toUri
import androidx.compose.foundation.layout.Arrangement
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
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.tiago.androidassistant.R
import com.tiago.androidassistant.ui.designsystem.AppTheme
import com.tiago.androidassistant.ui.designsystem.LumeButton
import com.tiago.androidassistant.ui.designsystem.LumeButtonVariant
import com.tiago.androidassistant.ui.designsystem.LumeCard
import com.tiago.androidassistant.ui.designsystem.LumeDivider
import com.tiago.androidassistant.ui.designsystem.LumeExpandable
import com.tiago.androidassistant.ui.designsystem.LumeIconTile
import com.tiago.androidassistant.ui.designsystem.LumeIcons
import com.tiago.androidassistant.ui.designsystem.LumeNotice
import com.tiago.androidassistant.ui.designsystem.LumeText
import com.tiago.androidassistant.ui.designsystem.LumeTone

/** Isenção de otimização de bateria (Doze/App Standby) para a escuta sempre ligada. */
object BatteryOptimization {

    fun isIgnoring(context: Context): Boolean =
        context.getSystemService(PowerManager::class.java)?.isIgnoringBatteryOptimizations(context.packageName) == true

    /**
     * Pede a isenção direto (diálogo do sistema); se não houver, abre a lista de otimização e,
     * por fim, os ajustes do app. App pessoal de assistente com escuta contínua: o uso de
     * REQUEST_IGNORE_BATTERY_OPTIMIZATIONS é o caso previsto pela plataforma.
     */
    @SuppressLint("BatteryLife")
    fun requestExemption(context: Context) {
        val candidates = listOf(
            Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, "package:${context.packageName}".toUri()),
            Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS),
            appSettingsIntent(context),
        )
        for (intent in candidates) {
            try {
                context.startActivity(intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                return
            } catch (_: ActivityNotFoundException) {
                // próximo
            }
        }
    }

    fun appSettingsIntent(context: Context): Intent =
        Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", context.packageName, null))
}

/** Estado da isenção, relido toda vez que a tela volta ao primeiro plano. */
@Composable
fun rememberIgnoringBatteryOptimizations(): Boolean {
    val context = LocalContext.current
    var ignoring by remember { mutableStateOf(BatteryOptimization.isIgnoring(context)) }
    val owner = LocalLifecycleOwner.current
    DisposableEffect(owner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) ignoring = BatteryOptimization.isIgnoring(context)
        }
        owner.lifecycle.addObserver(observer)
        onDispose { owner.lifecycle.removeObserver(observer) }
    }
    return ignoring
}

/** Configurações: bateria + passos da Samsung para a escuta sempre ligada não ser suspensa. */
@Composable
fun AlwaysListeningSection(modifier: Modifier = Modifier) {
    val context = LocalContext.current
    val ignoring = rememberIgnoringBatteryOptimizations()
    AlwaysListeningCard(
        ignoringBattery = ignoring,
        onAllow = { BatteryOptimization.requestExemption(context) },
        onOpenBatterySettings = {
            runCatching {
                context.startActivity(BatteryOptimization.appSettingsIntent(context).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            }
        },
        modifier = modifier,
    )
}

/** Cartão "Escuta sempre ligada" (sem estado, para previews). */
@Composable
fun AlwaysListeningCard(
    ignoringBattery: Boolean,
    onAllow: () -> Unit,
    onOpenBatterySettings: () -> Unit,
    modifier: Modifier = Modifier,
) {
    LumeCard(modifier = modifier) {
        Row(verticalAlignment = Alignment.Top) {
            LumeIconTile(LumeIcons.Headphones, LumeTone.SECONDARY)
            Spacer(Modifier.width(AppTheme.spacing.sm))
            Column(Modifier.weight(1f)) {
                LumeText(stringResource(R.string.settings_always_title), AppTheme.typography.titleMedium)
                Spacer(Modifier.height(AppTheme.spacing.xxs))
                LumeText(stringResource(R.string.assistant_always_on), AppTheme.typography.bodySmall, color = AppTheme.colors.muted)
            }
        }
        Spacer(Modifier.height(AppTheme.spacing.md))
        LumeNotice(
            title = stringResource(if (ignoringBattery) R.string.settings_battery_ok_title else R.string.settings_battery_restricted_title),
            text = stringResource(if (ignoringBattery) R.string.settings_battery_ok else R.string.settings_battery_restricted),
            tone = if (ignoringBattery) LumeTone.SUCCESS else LumeTone.WARNING,
            icon = if (ignoringBattery) LumeIcons.Check else LumeIcons.Battery,
        )
        Spacer(Modifier.height(AppTheme.spacing.sm))
        Column(verticalArrangement = Arrangement.spacedBy(AppTheme.spacing.cardGap)) {
            if (!ignoringBattery) {
                LumeButton(stringResource(R.string.settings_battery_button), onAllow, variant = LumeButtonVariant.WARM, compact = true)
            }
            LumeButton(
                stringResource(R.string.settings_battery_open_app_settings),
                onOpenBatterySettings,
                variant = LumeButtonVariant.SOFT,
                compact = true,
            )
        }
        Spacer(Modifier.height(AppTheme.spacing.sm))
        LumeDivider()
        LumeExpandable(stringResource(R.string.settings_samsung_title)) {
            LumeText(stringResource(R.string.settings_samsung_steps), AppTheme.typography.bodySmall, color = AppTheme.colors.muted)
        }
    }
}
