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
import com.tiago.androidassistant.R
import com.tiago.androidassistant.audio.AudioCapture
import com.tiago.androidassistant.audio.AudioCaptureState
import com.tiago.androidassistant.audio.AudioChunkListener
import com.tiago.androidassistant.audio.wake.KwsModelState
import com.tiago.androidassistant.audio.wake.KwsModelStore
import com.tiago.androidassistant.audio.wake.SherpaKwsWakeWordDetector
import com.tiago.androidassistant.audio.wake.WakeKeywords
import com.tiago.androidassistant.audio.wake.WakeWordDetector
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Foreground service (tipo `microphone`) do assistente: notificação persistente com
 * ação "Parar", um único [AudioCapture] e o KWS "hey jarvis" no idle.
 *
 * Ao detectar a wake word publica [AssistantEvents.publishWake] e para o KWS e o
 * microfone (stub: o pipeline STT/LLM/TTS entra na integração e deve, em vez de parar,
 * redirecionar o fan-out do mesmo [AudioCapture] para VAD/STT). [listen] rearma o KWS.
 *
 * Android 14+: FGS de microfone só pode iniciar com RECORD_AUDIO concedida e com o
 * app visível (restrição while-in-use); por isso [start] deve ser chamado pela UI.
 * Android 13+: sem POST_NOTIFICATIONS o serviço roda, mas a notificação fica oculta
 * (aparece só no gerenciador de tarefas) — a UI deve pedir a permissão antes.
 */
class AssistantService : Service() {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var setupJob: Job? = null
    private var capture: AudioCapture? = null
    private var detector: WakeWordDetector? = null

    // Escrito também pela thread de captura (ao detectar).
    @Volatile
    private var kwsListener: AudioChunkListener? = null
    private var inForeground = false

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        ensureChannel(this)
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) {
            shutdown()
            return START_NOT_STICKY
        }
        if (!enterForeground()) return START_NOT_STICKY
        // START ou LISTEN: o setup arma o KWS ao terminar; depois dele, LISTEN rearma.
        if (setupJob == null) setup() else armKws()
        return START_NOT_STICKY
    }

    override fun onDestroy() {
        scope.cancel()
        releaseAudio()
        AssistantEvents.publish(AssistantServiceStatus.Stopped)
        super.onDestroy()
    }

    /** startForeground logo no início (prazo de ~5 s depois de startForegroundService). */
    private fun enterForeground(): Boolean {
        if (inForeground) return true
        if (!AudioCapture.hasRecordPermission(this)) {
            fail("Permissão de microfone não concedida")
            return false
        }
        return try {
            ServiceCompat.startForeground(
                this,
                NOTIFICATION_ID,
                buildNotification(getString(R.string.assistant_service_preparing)),
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                    ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE
                } else {
                    0
                },
            )
            inForeground = true
            true
        } catch (e: Exception) {
            // SecurityException (sem permissão) ou ForegroundServiceStartNotAllowedException
            // (iniciado em background no Android 12+/14+).
            Log.w(TAG, "startForeground falhou", e)
            fail(e.message ?: e.javaClass.simpleName)
            false
        }
    }

    private fun setup() {
        setupJob = scope.launch {
            try {
                val store = KwsModelStore.create(applicationContext)
                val progressJob = launch {
                    store.state.collectLatest { s ->
                        if (s is KwsModelState.Downloading) publish(AssistantServiceStatus.Preparing(s.progress))
                    }
                }
                publish(AssistantServiceStatus.Preparing(null))
                val files = store.ensureReady()
                progressJob.cancel()
                val det = withContext(Dispatchers.Default) {
                    val keywords = WakeKeywords.materialize(applicationContext)
                    SherpaKwsWakeWordDetector(files, keywords)
                }
                detector = det
                capture = AudioCapture.create(applicationContext).also(::watchCapture)
                armKws()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.w(TAG, "Falha ao preparar o wake word", e)
                fail(e.message ?: e.javaClass.simpleName)
            }
        }
    }

    /** Liga o KWS no fan-out e abre o microfone. Chamado na main thread. */
    private fun armKws() {
        val det = detector ?: return // setup ainda em curso: ele arma ao terminar
        val cap = capture ?: return
        if (kwsListener != null && cap.isRunning) return // já escutando
        kwsListener?.let(cap::removeListener)
        det.reset()
        val listener = AudioChunkListener { chunk ->
            // Thread de captura.
            val detection = det.accept(chunk.samples).firstOrNull() ?: return@AudioChunkListener
            kwsListener?.let(cap::removeListener)
            kwsListener = null
            // Stub: sem pipeline ainda, solta o microfone até listen().
            cap.stop()
            AssistantEvents.publishWake(detection)
            scope.launch { updateNotification(getString(R.string.assistant_service_wake_detected)) }
        }
        kwsListener = listener
        cap.addListener(listener)
        if (cap.start()) {
            publish(AssistantServiceStatus.Listening)
        }
        // Falha de start já chega por watchCapture.
    }

    private fun watchCapture(cap: AudioCapture) {
        scope.launch {
            cap.state.collect { s ->
                if (s is AudioCaptureState.Error) fail("Microfone: ${s.message} (${s.error})")
            }
        }
    }

    private fun publish(status: AssistantServiceStatus) {
        AssistantEvents.publish(status)
        val text = when (status) {
            is AssistantServiceStatus.Preparing -> status.progress
                ?.let { getString(R.string.assistant_service_downloading, (it * 100).toInt()) }
                ?: getString(R.string.assistant_service_preparing)
            AssistantServiceStatus.Listening -> getString(R.string.assistant_service_listening)
            is AssistantServiceStatus.WakeDetected -> getString(R.string.assistant_service_wake_detected)
            is AssistantServiceStatus.Error -> getString(R.string.assistant_service_error, status.message)
            AssistantServiceStatus.Stopped -> return
        }
        updateNotification(text)
    }

    /** Publica o erro e encerra: sem captura, o FGS de microfone não deve ficar de pé. */
    private fun fail(message: String) {
        AssistantEvents.publish(AssistantServiceStatus.Error(message))
        shutdown(keepStatus = true)
    }

    private fun shutdown(keepStatus: Boolean = false) {
        setupJob?.cancel()
        releaseAudio()
        if (!keepStatus) AssistantEvents.publish(AssistantServiceStatus.Stopped)
        if (inForeground) {
            ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
            inForeground = false
        }
        stopSelf()
    }

    private fun releaseAudio() {
        capture?.release() // espera a thread de captura: depois disso o detector está livre
        capture = null
        kwsListener = null
        detector?.close()
        detector = null
    }

    private fun updateNotification(text: String) {
        if (!inForeground || !canPostNotifications(this)) return
        try {
            NotificationManagerCompat.from(this).notify(NOTIFICATION_ID, buildNotification(text))
        } catch (e: SecurityException) {
            Log.w(TAG, "Sem permissão para notificar", e)
        }
    }

    private fun buildNotification(text: String): Notification {
        val stop = PendingIntent.getService(
            this,
            REQUEST_STOP,
            Intent(this, AssistantService::class.java).setAction(ACTION_STOP),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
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
            .addAction(0, getString(R.string.assistant_service_stop), stop)
            .build()
    }

    companion object {
        private const val TAG = "AssistantService"
        const val CHANNEL_ID = "assistant_listening"
        private const val NOTIFICATION_ID = 1001
        private const val REQUEST_STOP = 1
        private const val REQUEST_OPEN = 2

        const val ACTION_START = "com.tiago.androidassistant.action.START"
        const val ACTION_STOP = "com.tiago.androidassistant.action.STOP"
        const val ACTION_LISTEN = "com.tiago.androidassistant.action.LISTEN"

        /**
         * Permissões de runtime que a UI deve pedir antes de [start]: RECORD_AUDIO
         * (obrigatória) e, no Android 13+, POST_NOTIFICATIONS (para a notificação aparecer).
         */
        fun missingPermissions(context: Context): List<String> = buildList {
            if (!AudioCapture.hasRecordPermission(context)) add(Manifest.permission.RECORD_AUDIO)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
                ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) !=
                PackageManager.PERMISSION_GRANTED
            ) {
                add(Manifest.permission.POST_NOTIFICATIONS)
            }
        }

        /**
         * Inicia o serviço (com o app em primeiro plano). Devolve `false` sem
         * RECORD_AUDIO ou se o sistema recusar o início do FGS.
         */
        fun start(context: Context): Boolean = send(context, ACTION_START)

        /** Rearma o KWS depois de uma wake word (até a integração do pipeline). */
        fun listen(context: Context): Boolean = send(context, ACTION_LISTEN)

        fun stop(context: Context) {
            context.stopService(Intent(context, AssistantService::class.java))
        }

        private fun send(context: Context, action: String): Boolean {
            if (!AudioCapture.hasRecordPermission(context)) {
                AssistantEvents.publish(AssistantServiceStatus.Error("Permissão de microfone não concedida"))
                return false
            }
            return try {
                ContextCompat.startForegroundService(
                    context,
                    Intent(context, AssistantService::class.java).setAction(action),
                )
                true
            } catch (e: IllegalStateException) {
                // ForegroundServiceStartNotAllowedException (Android 12+) é IllegalStateException.
                Log.w(TAG, "Início do serviço recusado", e)
                AssistantEvents.publish(AssistantServiceStatus.Error(e.message ?: "Início do serviço recusado"))
                false
            }
        }

        private fun canPostNotifications(context: Context): Boolean =
            NotificationManagerCompat.from(context).areNotificationsEnabled()

        private fun ensureChannel(context: Context) {
            NotificationManagerCompat.from(context).createNotificationChannel(
                NotificationChannelCompat.Builder(CHANNEL_ID, NotificationManagerCompat.IMPORTANCE_LOW)
                    .setName(context.getString(R.string.assistant_service_channel))
                    .setShowBadge(false)
                    .build(),
            )
        }
    }
}
