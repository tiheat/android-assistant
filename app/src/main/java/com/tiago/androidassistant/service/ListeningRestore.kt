package com.tiago.androidassistant.service

import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import com.tiago.androidassistant.voice.LegacyAssistantCleanup
import android.util.Log
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import com.tiago.androidassistant.AppContainer
import com.tiago.androidassistant.R
import com.tiago.androidassistant.audio.AudioCapture
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

private const val TAG = "ListeningRestore"

/**
 * Restaura a escuta "sempre ligada" depois do boot e da atualização do app.
 *
 * - `BOOT_COMPLETED` só chega depois do 1º desbloqueio após reiniciar (o app não é
 *   directBootAware): DataStore e modelos ficam no armazenamento credencial-encriptado, que
 *   só abre com o desbloqueio. Antes disso não há escuta.
 * - `MY_PACKAGE_REPLACED`: a atualização mata o processo; a escuta volta sozinha.
 * - Ambos são isenções para iniciar FGS a partir do background no Android 12/13. No
 *   Android 15 (targetSdk 35) `BOOT_COMPLETED` não pode iniciar FGS de microfone: aí o
 *   início falha e [ListeningRestoreNotification] pede um toque para reativar.
 */
class ListeningRestoreReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != Intent.ACTION_BOOT_COMPLETED && intent.action != Intent.ACTION_MY_PACKAGE_REPLACED) return
        // Atualização/boot no Android ≤ 11: limpa estado gravado que manteria o assistente ligado.
        LegacyAssistantCleanup.run(context)
        val pending = goAsync()
        val app = context.applicationContext
        CoroutineScope(SupervisorJob() + Dispatchers.IO).launch {
            try {
                val always = AppContainer.get(app).settingsRepository.isAlwaysListening()
                if (!ListeningPolicy.shouldRestore(always, AudioCapture.hasRecordPermission(app))) {
                    Log.i(TAG, "${intent.action}: nada a restaurar (sempre ligada=$always)")
                    return@launch
                }
                Log.i(TAG, "${intent.action}: restaurando a escuta sempre ligada")
                AssistantService.restore(app)?.let { error ->
                    Log.w(TAG, "Início recusado: $error")
                    ListeningRestoreNotification.post(app, error)
                }
            } catch (e: Exception) {
                Log.w(TAG, "Falha ao restaurar a escuta", e)
            } finally {
                pending.finish()
            }
        }
    }
}

/** "Escuta pausada — toque para reativar": um toque na notificação pode iniciar o FGS de microfone. */
object ListeningRestoreNotification {
    private const val NOTIFICATION_ID = 1002
    private const val REQUEST_RESUME = 10

    fun post(context: Context, reason: String?) {
        val resume = PendingIntent.getForegroundService(
            context,
            REQUEST_RESUME,
            Intent(context, AssistantService::class.java).setAction(AssistantService.ACTION_START),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        val notification = NotificationCompat.Builder(context, AssistantService.CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_stat_assistant)
            .setContentTitle(context.getString(R.string.assistant_restore_title))
            .setContentText(context.getString(R.string.assistant_restore_text))
            .setStyle(
                NotificationCompat.BigTextStyle().bigText(
                    context.getString(R.string.assistant_restore_text) + (reason?.let { "\n($it)" } ?: ""),
                ),
            )
            .setContentIntent(resume)
            .setAutoCancel(true)
            .setCategory(NotificationCompat.CATEGORY_STATUS)
            .build()
        try {
            AssistantService.ensureChannel(context)
            NotificationManagerCompat.from(context).notify(NOTIFICATION_ID, notification)
        } catch (e: SecurityException) {
            Log.w(TAG, "Sem permissão para notificar", e)
        }
    }

    fun cancel(context: Context) {
        NotificationManagerCompat.from(context).cancel(NOTIFICATION_ID)
    }
}
