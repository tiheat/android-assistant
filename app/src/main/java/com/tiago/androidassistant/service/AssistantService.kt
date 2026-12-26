package com.tiago.androidassistant.service

import android.Manifest
import android.app.Notification
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import android.util.Log
import androidx.core.app.NotificationChannelCompat
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import com.tiago.androidassistant.AppContainer
import com.tiago.androidassistant.R
import com.tiago.androidassistant.voice.LegacyAssistantCleanup
import com.tiago.androidassistant.audio.AudioCapture
import com.tiago.androidassistant.core.AssistantController
import com.tiago.androidassistant.core.AssistantState
import com.tiago.androidassistant.core.ModelDownloadMode
import com.tiago.androidassistant.core.isTurnActive
import com.tiago.androidassistant.observability.Attr
import com.tiago.androidassistant.observability.ServiceReason
import com.tiago.androidassistant.observability.TelemetryAttrs
import com.tiago.androidassistant.observability.TelemetryEvent
import com.tiago.androidassistant.observability.safe
import com.tiago.androidassistant.ui.assistant.AssistantPresentation
import com.tiago.androidassistant.ui.assistant.MainAction
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch

/**
 * Foreground service (tipo `microphone`) que mantém a sessão do [AssistantController]
 * viva com o app em segundo plano: notificação persistente com o estado atual, ação
 * "Parar" e, durante uma interação, "Cancelar".
 *
 * O serviço é dono do ciclo de vida da sessão: [start] → `controller.start()`; quando a
 * sessão termina (parada ou falha) o serviço sai do foreground e se encerra.
 *
 * Android 14+: FGS de microfone só pode iniciar com RECORD_AUDIO concedida e com o
 * app visível (restrição while-in-use); por isso [start] é chamado pela UI.
 * Android 13+: sem POST_NOTIFICATIONS o serviço roda, mas a notificação fica oculta
 * (aparece só no gerenciador de tarefas) — a UI pede a permissão antes.
 */
class AssistantService : Service() {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var stateJob: Job? = null
    private var inForeground = false
    private var retryJob: Job? = null
    private var retryAttempt = 0

    /** Modo de download da sessão/tentativa atual: manual (UI) ou restauração automática. */
    private var downloadMode = ModelDownloadMode.ALLOW_METERED

    /** Parado por Parar/recentes: não tenta de novo nem restaura nesta vida do serviço. */
    private var stoppedByUser = false

    private val settings get() = AppContainer.get(this).settingsRepository

    private val controller: AssistantController
        get() = AppContainer.get(this).assistantController

    /** Telemetria (ADR 0029): só motivos fixos ([ServiceReason]); nunca quebra o serviço. */
    private val telemetry by lazy { AppContainer.get(this).telemetry.safe() }

    private fun track(event: TelemetryEvent, reason: ServiceReason, extra: TelemetryAttrs.Builder.() -> Unit = {}) {
        telemetry.event(event, TelemetryAttrs.of { put(Attr.REASON, reason); extra() })
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        ensureChannel(this)
        LegacyAssistantCleanup.run(this)
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_STOP -> stopByUser()
            ACTION_CANCEL_TURN -> controller.cancelTurn()
            ACTION_INVOKE -> if (enterForeground(restoring = false)) {
                track(TelemetryEvent.SERVICE_STARTED, ServiceReason.INVOKE)
                watchState()
                downloadMode = ModelDownloadMode.ALLOW_METERED
                controller.invoke(::onSessionEnd, downloadMode = ModelDownloadMode.ALLOW_METERED)
            }
            ACTION_START -> if (enterForeground(restoring = false)) {
                track(TelemetryEvent.SERVICE_STARTED, ServiceReason.START)
                stoppedByUser = false
                retryJob?.cancel()
                watchState()
                // Ação explícita do usuário na UI: baixar modelos é permitido mesmo em rede medida.
                downloadMode = ModelDownloadMode.ALLOW_METERED
                controller.start(::onSessionEnd, downloadMode = ModelDownloadMode.ALLOW_METERED)
            }
            // Boot/atualização (ACTION_RESTORE) ou reinício sticky depois de o sistema matar
            // o processo (intent nulo): só volta a escutar com o modo "sempre ligada".
            else -> if (enterForeground(restoring = true)) {
                track(TelemetryEvent.SERVICE_STARTED, ServiceReason.RESTORE)
                watchState()
                scope.launch { restoreIfEnabled() }
            }
        }
        // Sticky: se o sistema matar o processo, ele recria o serviço e restoreIfEnabled decide.
        return START_STICKY
    }

    private suspend fun restoreIfEnabled() {
        val always = settings.isAlwaysListening()
        val hasMic = AudioCapture.hasRecordPermission(this)
        val canRestore = ListeningPolicy.shouldRestore(always, hasMic)
        val requiresDownload = canRestore && controller.requiresModelDownload()
        val action = ListeningPolicy.restoreAction(
            alwaysListening = always,
            hasMicPermission = hasMic,
            requiresModelDownload = requiresDownload,
            activeNetworkMetered = AppContainer.get(this).networkStatus.isActiveNetworkMetered(),
        )
        track(
            TelemetryEvent.SERVICE_RESTORE,
            when (action) {
                RestoreAction.SKIP -> ServiceReason.RESTORE_SKIP
                RestoreAction.WAIT_FOR_UNMETERED_NETWORK -> ServiceReason.RESTORE_WAIT_UNMETERED
                RestoreAction.START -> ServiceReason.RESTORE_START
            },
        )
        when (action) {
            RestoreAction.SKIP -> shutdown(ServiceReason.RESTORE_SKIP)
            RestoreAction.WAIT_FOR_UNMETERED_NETWORK -> {
                Log.i(TAG, "Restauração adiada: faltam modelos e a rede ativa é medida")
                scheduleDeferredRestore()
            }
            RestoreAction.START -> {
                Log.i(TAG, "Restaurando a escuta sempre ligada")
                stoppedByUser = false
                downloadMode = ModelDownloadMode.UNMETERED_ONLY
                controller.start(::onSessionEnd, downloadMode = ModelDownloadMode.UNMETERED_ONLY)
            }
        }
    }

    /**
     * Restauração automática em rede medida com modelos faltando: não baixa ~104 MB sem o
     * usuário ver. Mantém a notificação de espera e tenta de novo com espera crescente
     * (30 s … 10 min); quando o Wi-Fi/rede não medida voltar, baixa e escuta. O usuário pode
     * tocar Iniciar escuta na UI (ALLOW_METERED) quando quiser baixar na rede atual.
     */
    private fun scheduleDeferredRestore() {
        val delayMs = ListeningPolicy.retryDelayMs(
            alwaysListening = true,
            stoppedByUser = stoppedByUser,
            attempt = retryAttempt,
        )
        if (delayMs == null) {
            shutdown(ServiceReason.RESTORE_WAIT_UNMETERED)
            return
        }
        retryAttempt++
        track(TelemetryEvent.SERVICE_RETRY, ServiceReason.RESTORE_WAIT_UNMETERED) {
            put(Attr.ATTEMPT, retryAttempt)
            put(Attr.DELAY_MS, delayMs)
        }
        Log.i(TAG, "Nova tentativa de restauração em ${delayMs / 1000} s (aguardando rede não medida)")
        updateNotification(getString(R.string.assistant_service_waiting_unmetered, delayMs / 1000), turnAction = null)
        val next = scope.launch {
            delay(delayMs)
            if (!stoppedByUser) restoreIfEnabled()
        }
        retryJob?.cancel()
        retryJob = next
    }

    /** O app saiu dos recentes: a escuta sob demanda acaba; a sempre ligada continua. */
    override fun onTaskRemoved(rootIntent: Intent?) {
        super.onTaskRemoved(rootIntent)
        scope.launch {
            if (ListeningPolicy.stopOnTaskRemoved(settings.isAlwaysListening())) {
                Log.i(TAG, "App removido dos recentes: parando a escuta sob demanda")
                stoppedByUser = true
                controller.stop()
                shutdown(ServiceReason.TASK_REMOVED)
            }
        }
    }

    /** "Parar" (notificação): desliga também o modo sempre ligada, senão voltaria no boot. */
    private fun stopByUser() {
        stoppedByUser = true
        retryJob?.cancel()
        controller.stop()
        scope.launch {
            settings.setAlwaysListening(false)
            shutdown(ServiceReason.STOP_BY_USER)
        }
    }

    /**
     * A sessão terminou (parada, falha ou invocação atendida). No modo sempre ligada, uma
     * falha (microfone ocupado por ligação, modelo…) é tentada de novo com espera crescente,
     * com o serviço e a notificação de pé; senão o serviço sai.
     */
    private fun onSessionEnd() {
        scope.launch {
            val state = controller.state.value
            val delayMs = if (state is AssistantState.Error) {
                ListeningPolicy.retryDelayMs(settings.isAlwaysListening(), stoppedByUser, retryAttempt)
            } else {
                null
            }
            // "Tentar de novo"/invocação logo depois da falha já abriu outra sessão (ela tem o
            // próprio onSessionEnd): encerrar aqui pararia o serviço e o onDestroy derrubaria
            // a sessão nova. Conferido depois da leitura do DataStore, a janela da corrida.
            if (controller.hasActiveSession()) {
                Log.i(TAG, "Sessão terminou, mas outra já começou: o serviço segue")
                return@launch
            }
            if (delayMs == null) {
                shutdown(ServiceReason.SESSION_ENDED)
                return@launch
            }
            retryAttempt++
            track(TelemetryEvent.SERVICE_RETRY, ServiceReason.SESSION_ENDED) {
                put(Attr.ATTEMPT, retryAttempt)
                put(Attr.DELAY_MS, delayMs)
            }
            Log.i(TAG, "Sessão falhou (${(state as AssistantState.Error).message}); nova tentativa em ${delayMs / 1000} s")
            updateNotification(getString(R.string.assistant_service_retrying, state.message, delayMs / 1000), turnAction = null)
            val next = scope.launch {
                delay(delayMs)
                if (!stoppedByUser) {
                    if (downloadMode == ModelDownloadMode.UNMETERED_ONLY) {
                        // Retry da restauração automática: reavalia rede/modelos antes de subir.
                        restoreIfEnabled()
                    } else {
                        controller.start(::onSessionEnd, downloadMode = downloadMode)
                    }
                }
            }
            retryJob?.cancel()
            retryJob = next
        }
    }

    override fun onDestroy() {
        retryJob?.cancel()
        controller.stop()
        scope.cancel()
        super.onDestroy()
    }

    /** startForeground logo no início (prazo de ~5 s depois de startForegroundService). */
    private fun enterForeground(restoring: Boolean): Boolean {
        if (inForeground) return true
        if (!AudioCapture.hasRecordPermission(this)) {
            Log.w(TAG, "Sem RECORD_AUDIO: serviço não sobe")
            track(TelemetryEvent.SERVICE_FOREGROUND_FAILED, ServiceReason.NO_PERMISSION) { put(Attr.RESTORING, restoring) }
            stopSelf()
            return false
        }
        return try {
            ServiceCompat.startForeground(
                this,
                NOTIFICATION_ID,
                buildNotification(getString(R.string.assistant_service_preparing), turnAction = null),
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                    ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE
                } else {
                    0
                },
            )
            inForeground = true
            ListeningRestoreNotification.cancel(this)
            true
        } catch (e: Exception) {
            // SecurityException (sem permissão) ou ForegroundServiceStartNotAllowedException
            // (iniciado em background no Android 12+/14+).
            Log.w(TAG, "startForeground falhou", e)
            track(
                TelemetryEvent.SERVICE_FOREGROUND_FAILED,
                if (restoring) ServiceReason.RESTORE else ServiceReason.START,
            ) { put(Attr.RESTORING, restoring) }
            // Restauração sem o usuário recusada (Android 14+ restringe FGS de microfone
            // vindo do background): pede um toque na notificação para reativar.
            if (restoring) ListeningRestoreNotification.post(this, e.message)
            stopSelf()
            false
        }
    }

    private fun watchState() {
        if (stateJob != null) return
        stateJob = scope.launch {
            launch {
                // Escutando de novo: zera a espera das novas tentativas.
                controller.state.collect { if (it == AssistantState.Listening) retryAttempt = 0 }
            }
            controller.state
                .map { s -> notificationText(s) to AssistantPresentation.turnAction(s) }
                .distinctUntilChanged()
                .collect { (text, turnAction) ->
                    if (text != null) updateNotification(text, turnAction)
                }
        }
    }

    private fun notificationText(state: AssistantState): String? = when (state) {
        is AssistantState.Preparing -> state.progress
            ?.let { getString(R.string.assistant_service_downloading, (it * 100).toInt()) }
            ?: getString(R.string.assistant_service_preparing)
        AssistantState.Listening -> getString(R.string.assistant_service_listening)
        is AssistantState.Capturing -> getString(R.string.assistant_service_capturing)
        AssistantState.Transcribing -> getString(R.string.assistant_service_transcribing)
        AssistantState.Thinking -> getString(R.string.assistant_service_thinking)
        AssistantState.Speaking -> getString(R.string.assistant_service_speaking)
        AssistantState.SpeakingListening -> getString(R.string.assistant_service_speaking_listening)
        is AssistantState.Confirming -> getString(R.string.assistant_service_confirming)
        is AssistantState.Error -> getString(R.string.assistant_service_error, state.message)
        AssistantState.Stopped -> null
    }

    private fun shutdown(reason: ServiceReason) {
        track(TelemetryEvent.SERVICE_STOPPED, reason)
        stateJob?.cancel()
        stateJob = null
        if (inForeground) {
            ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
            inForeground = false
        }
        stopSelf()
    }

    private fun updateNotification(text: String, turnAction: MainAction?) {
        if (!inForeground || !canPostNotifications(this)) return
        try {
            NotificationManagerCompat.from(this).notify(NOTIFICATION_ID, buildNotification(text, turnAction))
        } catch (e: SecurityException) {
            Log.w(TAG, "Sem permissão para notificar", e)
        }
    }

    /** [turnAction]: Parar (pensando/falando) ou Cancelar (ouvindo/transcrevendo) o turno; `null` = nenhuma. */
    private fun buildNotification(text: String, turnAction: MainAction?): Notification {
        val open = packageManager.getLaunchIntentForPackage(packageName)?.let {
            PendingIntent.getActivity(this, REQUEST_OPEN, it, PendingIntent.FLAG_IMMUTABLE)
        }
        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_stat_assistant)
            .setContentTitle(getString(R.string.assistant_service_title))
            .setContentText(text)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setSilent(true)
            .setCategory(NotificationCompat.CATEGORY_SERVICE)
            .setForegroundServiceBehavior(NotificationCompat.FOREGROUND_SERVICE_IMMEDIATE)
            .setContentIntent(open)
            .apply {
                val label = when (turnAction) {
                    MainAction.STOP_REPLY -> R.string.assistant_service_stop_reply
                    MainAction.CANCEL -> R.string.assistant_service_cancel
                    else -> null
                }
                if (label != null) addAction(0, getString(label), actionIntent(ACTION_CANCEL_TURN, REQUEST_CANCEL))
            }
            .addAction(0, getString(R.string.assistant_service_stop), actionIntent(ACTION_STOP, REQUEST_STOP))
            .build()
    }

    private fun actionIntent(action: String, requestCode: Int): PendingIntent = PendingIntent.getService(
        this,
        requestCode,
        Intent(this, AssistantService::class.java).setAction(action),
        PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
    )

    companion object {
        private const val TAG = "AssistantService"
        const val CHANNEL_ID = "assistant_listening"
        private const val NOTIFICATION_ID = 1001
        private const val REQUEST_STOP = 1
        private const val REQUEST_OPEN = 2
        private const val REQUEST_CANCEL = 3

        const val ACTION_START = "com.tiago.androidassistant.action.START"
        const val ACTION_STOP = "com.tiago.androidassistant.action.STOP"
        const val ACTION_CANCEL_TURN = "com.tiago.androidassistant.action.CANCEL_TURN"
        const val ACTION_INVOKE = "com.tiago.androidassistant.action.INVOKE"
        const val ACTION_RESTORE = "com.tiago.androidassistant.action.RESTORE"

        /**
         * Permissões de runtime que a UI deve pedir antes de [start]: RECORD_AUDIO
         * (obrigatória), no Android 13+ POST_NOTIFICATIONS (para a notificação aparecer) e, no Android 17+
         * com servidor na LAN ([needsLocalNetwork]), ACCESS_LOCAL_NETWORK.
         */
        fun missingPermissions(context: Context, needsLocalNetwork: Boolean = false): List<String> = buildList {
            if (!AudioCapture.hasRecordPermission(context)) add(Manifest.permission.RECORD_AUDIO)
            // Android 17 (targetSdk 37): conexão a host da LAN exige ACCESS_LOCAL_NETWORK. Opcional: a
            // negação não bloqueia a escuta (só a chamada ao servidor local falha, com erro de rede).
            if (needsLocalNetwork && Build.VERSION.SDK_INT >= 37 &&
                ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_LOCAL_NETWORK) !=
                PackageManager.PERMISSION_GRANTED
            ) {
                add(Manifest.permission.ACCESS_LOCAL_NETWORK)
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
                ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) !=
                PackageManager.PERMISSION_GRANTED
            ) {
                add(Manifest.permission.POST_NOTIFICATIONS)
            }
        }

        /**
         * Inicia o serviço e a sessão de escuta (com o app em primeiro plano).
         * Devolve `null` se pediu o início, ou o motivo da recusa.
         */
        fun start(context: Context): String? = send(context, ACTION_START)

        /**
         * Invocação do assistente (botão/gesto do sistema): captura um comando sem wake word.
         * Chamado pela superfície de assistência visível (FGS de microfone exige app visível).
         */
        fun invoke(context: Context): String? = send(context, ACTION_INVOKE)

        /**
         * Boot/atualização do app: sobe o serviço, que só volta a escutar se o modo
         * "sempre ligada" estiver ativo. `null` = pedido aceito.
         */
        fun restore(context: Context): String? = send(context, ACTION_RESTORE)

        private fun send(context: Context, action: String): String? {
            if (!AudioCapture.hasRecordPermission(context)) return "Permissão de microfone não concedida"
            return try {
                ContextCompat.startForegroundService(
                    context,
                    Intent(context, AssistantService::class.java).setAction(action),
                )
                null
            } catch (e: IllegalStateException) {
                // ForegroundServiceStartNotAllowedException (Android 12+) é IllegalStateException.
                Log.w(TAG, "Início do serviço recusado", e)
                e.message ?: "Início do serviço recusado pelo sistema"
            }
        }

        /** Para a sessão e o serviço. */
        fun stop(context: Context) {
            AppContainer.get(context).assistantController.stop()
            context.stopService(Intent(context, AssistantService::class.java))
        }

        private fun canPostNotifications(context: Context): Boolean =
            NotificationManagerCompat.from(context).areNotificationsEnabled()

        internal fun ensureChannel(context: Context) {
            NotificationManagerCompat.from(context).createNotificationChannel(
                NotificationChannelCompat.Builder(CHANNEL_ID, NotificationManagerCompat.IMPORTANCE_LOW)
                    .setName(context.getString(R.string.assistant_service_channel))
                    .setShowBadge(false)
                    .build(),
            )
        }
    }
}
