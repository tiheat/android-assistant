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
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.tiago.androidassistant.R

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
    Surface(
        color = MaterialTheme.colorScheme.surfaceVariant,
        shape = MaterialTheme.shapes.medium,
        modifier = modifier.fillMaxWidth(),
    ) {
        Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(stringResource(R.string.settings_always_title), style = MaterialTheme.typography.titleSmall)
            Text(
                stringResource(if (ignoring) R.string.settings_battery_ok else R.string.settings_battery_restricted),
                style = MaterialTheme.typography.bodyMedium,
                color = if (ignoring) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.error,
            )
            if (!ignoring) {
                OutlinedButton(onClick = { BatteryOptimization.requestExemption(context) }) {
                    Text(stringResource(R.string.settings_battery_button))
                }
            }
            Text(stringResource(R.string.settings_samsung_title), style = MaterialTheme.typography.labelLarge)
            Text(
                stringResource(R.string.settings_samsung_steps),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            TextButton(onClick = {
                runCatching {
                    context.startActivity(BatteryOptimization.appSettingsIntent(context).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                }
            }) { Text(stringResource(R.string.settings_battery_open_app_settings)) }
        }
    }
}
