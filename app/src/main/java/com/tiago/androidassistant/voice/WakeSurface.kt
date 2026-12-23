package com.tiago.androidassistant.voice

import android.app.KeyguardManager
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.role.RoleManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import android.os.Process
import android.os.SystemClock
import android.provider.Settings
import android.util.Log
import androidx.annotation.VisibleForTesting
import androidx.core.app.NotificationChannelCompat
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import com.tiago.androidassistant.R
import com.tiago.androidassistant.core.AssistantSurface
import com.tiago.androidassistant.core.VoiceRebindDecision
import com.tiago.androidassistant.core.VoiceRebindPolicy
import com.tiago.androidassistant.core.WakeSurfaceAction
import com.tiago.androidassistant.core.WakeSurfacePolicy
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicInteger

private const val TAG = "WakeSurface"

/** Quantas telas do app estão visíveis (tela principal e painel). */
object AppVisibility {
    private val visible = AtomicInteger(0)

    val isVisible: Boolean get() = visible.get() > 0

    fun onStart() {
        visible.incrementAndGet()
    }

    fun onStop() {
        visible.updateAndGet { (it - 1).coerceAtLeast(0) }
    }
}

/**
 * Mostra o painel do assistente quando "Hey Jarvis" dispara com o app fora da tela.
 *
 * - Assistente digital com o serviço de voz vinculado: `showSession()`. É o caminho documentado
 *   para assistentes; a sessão abre a [AssistActivity] (showWhenLocked/turnScreenOn), como na
 *   invocação pelo botão — inclusive com a tela bloqueada ou apagada.
 * - Assistente digital, mas sem o serviço vinculado (o sistema não religa depois de uma parada
 *   forçada: `dumpsys voiceinteraction` fica com `mService=null`): [VoiceServiceBinding] pede o
 *   religamento, e a sessão abre quando o serviço fica pronto.
 * - Sem sessão: com "Aparecer sobre outros apps" concedido (até o Android 14), abre a atividade
 *   direto; senão, notificação com full-screen intent (abre com a tela bloqueada/apagada; com o
 *   aparelho em uso o Android só mostra o heads-up, e o painel abre ao tocar). Com as
 *   notificações desligadas não há superfície: só log, a interação segue por voz (ADR 0016).
 */
class SystemAssistantSurface(context: Context) : AssistantSurface {
    private val appContext = context.applicationContext
    private val main = Handler(Looper.getMainLooper())

    override fun showForWake() {
        main.post { show() }
    }

    private fun show() {
        val power = appContext.getSystemService(PowerManager::class.java)
        val keyguard = appContext.getSystemService(KeyguardManager::class.java)
        val interactive = power?.isInteractive ?: true
        val canStart = canStartActivityFromBackground(appContext)
        val action = WakeSurfacePolicy.decide(
            appVisible = AppVisibility.isVisible,
            voiceServiceActive = AssistantInteractionService.active != null,
            assistantRoleHeld = VoiceServiceBinding.isAssistant(appContext),
            canStartActivity = canStart,
        )
        Log.i(TAG, "wake → $action (tela ligada=$interactive, bloqueado=${keyguard?.isKeyguardLocked})")
        // Com a tela apagada, a sessão/atividade sozinha pode não acender o aparelho (diferente
        // do botão de assistente, que é uma tecla e já acorda a tela): acende antes.
        if (!interactive && action != WakeSurfaceAction.NONE) ScreenWaker.wake(appContext)
        when (action) {
            WakeSurfaceAction.NONE -> Unit
            WakeSurfaceAction.SHOW_SESSION -> if (!AssistantInteractionService.showSessionForWake()) fallback(canStart)
            WakeSurfaceAction.REBIND_THEN_SHOW_SESSION -> {
                VoiceServiceBinding.requestRebind(appContext, "wake word")
                awaitVoiceService(REBIND_WAIT_MS) { ready ->
                    when {
                        AppVisibility.isVisible -> Unit
                        ready && AssistantInteractionService.showSessionForWake() -> Log.i(TAG, "sessão aberta após religar o serviço de voz")
                        else -> {
                            Log.w(TAG, "serviço de voz não voltou em ${REBIND_WAIT_MS} ms")
                            fallback(canStart)
                        }
                    }
                }
            }
            WakeSurfaceAction.START_ACTIVITY -> startPanel()
            WakeSurfaceAction.FULL_SCREEN_NOTIFICATION -> WakePanelNotification.post(appContext)
        }
    }

    private fun fallback(canStart: Boolean) {
        when (WakeSurfacePolicy.fallback(canStart)) {
            WakeSurfaceAction.START_ACTIVITY -> startPanel()
            else -> WakePanelNotification.post(appContext)
        }
    }

    /** Só com "Aparecer sobre outros apps" (isenção de abrir atividade em segundo plano). */
    private fun startPanel() {
        runCatching {
            appContext.startActivity(
                AssistActivity.intent(appContext, AssistActivity.SOURCE_WAKE).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
            )
        }.onFailure {
            Log.w(TAG, "abrir o painel direto falhou", it)
            WakePanelNotification.post(appContext)
        }
    }

    private fun awaitVoiceService(timeoutMs: Long, onResult: (Boolean) -> Unit) {
        val deadline = SystemClock.elapsedRealtime() + timeoutMs
        val check = object : Runnable {
            override fun run() {
                when {
                    AssistantInteractionService.active != null -> onResult(true)
                    SystemClock.elapsedRealtime() >= deadline -> onResult(false)
                    else -> main.postDelayed(this, 100)
                }
            }
        }
        check.run()
    }

    private companion object {
        /** Espera pelo serviço de voz religado (no emulador volta em menos de 1 s). */
        const val REBIND_WAIT_MS = 3_000L
    }
}

/**
 * Abrir atividade do segundo plano sem sessão: isenção de quem tem "Aparecer sobre outros
 * apps". No Android 15+ a isenção exige uma janela sobreposta visível, que o app não tem.
 */
fun canStartActivityFromBackground(context: Context): Boolean =
    Build.VERSION.SDK_INT < Build.VERSION_CODES.VANILLA_ICE_CREAM && Settings.canDrawOverlays(context)

/**
 * Religa o serviço de voz quando o sistema o perdeu. Depois de uma parada forçada (Forçar
 * parada, `am instrument`, algumas atualizações), o VoiceInteractionManagerService mantém a
 * ligação morta (`mBound=true mService=null`) e só religa quando o pacote, a configuração ou o
 * papel mudam; sem isso a sessão não abre e o botão de assistente também não funciona.
 *
 * Sem permissão especial, o app muda o estado declarado do próprio componente entre DEFAULT e
 * ENABLED (sempre habilitado, então o papel de assistente não é afetado). O sistema recebe
 * `PACKAGE_CHANGED` com o componente do serviço de voz e refaz a ligação (`onPackageModified` →
 * `switchImplementationIfNeeded(force = true)`).
 *
 * Só sob evidência ([VoiceRebindPolicy]): pedido apenas quando a wake word disparou com o app
 * fora da tela e o serviço continua sem vínculo depois do período de carência do processo; não
 * há mais verificação "às cegas" ao abrir o app ou ao subir a escuta. Cada decisão vai para o
 * log com a contagem acumulada (`adb logcat -s WakeSurface`).
 */
object VoiceServiceBinding {
    @Volatile
    private var lastRequestMs: Long? = null

    /** Carência após o processo subir; os testes instrumentados zeram (o `am instrument` acabou de subir o processo). */
    @VisibleForTesting
    @Volatile
    var startupGraceMs: Long = VoiceRebindPolicy.STARTUP_GRACE_MS

    private val counts = ConcurrentHashMap<VoiceRebindDecision, AtomicInteger>()
    private val failures = AtomicInteger()

    /** Contagem das decisões nesta vida do processo (diagnóstico); `REQUEST` só conta pedidos aceitos. */
    fun diagnostics(): Map<VoiceRebindDecision, Int> = counts.mapValues { it.value.get() }

    fun isAssistant(context: Context): Boolean {
        if (!AssistantRole.isSupported(context)) return false
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            val roles = context.getSystemService(RoleManager::class.java)
            if (roles != null && roles.isRoleAvailable(RoleManager.ROLE_ASSISTANT)) {
                return runCatching { roles.isRoleHeld(RoleManager.ROLE_ASSISTANT) }.getOrDefault(false)
            }
        }
        val current = Settings.Secure.getString(context.contentResolver, "voice_interaction_service")
        return current == ComponentName(context, AssistantInteractionService::class.java).flattenToString()
    }

    /**
     * Wake word disparou e o serviço não está vinculado: pede o religamento se a política
     * permitir. Devolve a decisão (registrada no log com a contagem).
     */
    @Synchronized
    fun requestRebind(context: Context, reason: String): VoiceRebindDecision {
        val now = SystemClock.elapsedRealtime()
        val supported = AssistantRole.isSupported(context)
        val active = AssistantInteractionService.active != null
        val decision = VoiceRebindPolicy.decide(
            supported = supported,
            voiceServiceActive = active,
            assistantRoleHeld = supported && !active && isAssistant(context),
            sessionVisible = AppVisibility.isVisible,
            processUptimeMs = now - Process.getStartElapsedRealtime(),
            nowMs = now,
            lastRequestMs = lastRequestMs,
            startupGraceMs = startupGraceMs,
        )
        if (decision != VoiceRebindDecision.REQUEST) {
            record(decision, reason)
            return decision
        }
        val component = ComponentName(context, AssistantInteractionService::class.java)
        val pm = context.packageManager
        val toggled = runCatching {
            val next = if (pm.getComponentEnabledSetting(component) == PackageManager.COMPONENT_ENABLED_STATE_ENABLED) {
                PackageManager.COMPONENT_ENABLED_STATE_DEFAULT
            } else {
                PackageManager.COMPONENT_ENABLED_STATE_ENABLED
            }
            pm.setComponentEnabledSetting(component, next, PackageManager.DONT_KILL_APP)
            next
        }
        // Só um pedido que de fato chegou ao sistema conta para o intervalo mínimo e a contagem.
        toggled.onSuccess { next ->
            lastRequestMs = now
            record(VoiceRebindDecision.REQUEST, "$reason; estado do componente → $next")
        }.onFailure {
            failures.incrementAndGet()
            Log.w(TAG, "religar serviço de voz ($reason) falhou (#${failures.get()}); não consome o intervalo", it)
        }
        return decision
    }

    private fun record(decision: VoiceRebindDecision, detail: String) {
        val count = counts.getOrPut(decision) { AtomicInteger() }.incrementAndGet()
        Log.i(TAG, "religar serviço de voz ($detail): $decision #$count; acumulado=${diagnostics()}; falhas=${failures.get()}")
    }
}

/**
 * Acende a tela por alguns segundos (`ACQUIRE_CAUSES_WAKEUP`) para o painel aparecer sobre a
 * tela bloqueada. No Android 14+ isso exige a permissão TURN_SCREEN_ON (declarada); até o 13
 * vale para qualquer app. Solto quando o painel aparece ou no teto.
 */
object ScreenWaker {
    private const val HOLD_MS = 10_000L
    private var lock: PowerManager.WakeLock? = null

    @Suppress("DEPRECATION") // SCREEN_BRIGHT_WAKE_LOCK: único jeito público de acender a tela a partir do app
    @Synchronized
    fun wake(context: Context) {
        val power = context.getSystemService(PowerManager::class.java) ?: return
        val wl = lock ?: power.newWakeLock(
            PowerManager.SCREEN_BRIGHT_WAKE_LOCK or PowerManager.ACQUIRE_CAUSES_WAKEUP or PowerManager.ON_AFTER_RELEASE,
            "AndroidAssistant:wakeScreen",
        ).apply { setReferenceCounted(false) }.also { lock = it }
        runCatching { wl.acquire(HOLD_MS) }.onFailure { Log.w(TAG, "não acendeu a tela", it) }
        Log.i(TAG, "tela acesa para o painel (interactive=${power.isInteractive})")
    }

    @Synchronized
    fun release() {
        runCatching { lock?.takeIf { it.isHeld }?.release() }
    }
}

/** Notificação de alta prioridade que abre o painel (fallback sem o papel de assistente). */
object WakePanelNotification {
    private const val CHANNEL_ID = "assistant_wake"
    private const val NOTIFICATION_ID = 1003
    private const val REQUEST_PANEL = 20

    fun post(context: Context) {
        ensureChannel(context)
        val panel = PendingIntent.getActivity(
            context,
            REQUEST_PANEL,
            AssistActivity.intent(context, AssistActivity.SOURCE_WAKE).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        val canFullScreen = Build.VERSION.SDK_INT < Build.VERSION_CODES.UPSIDE_DOWN_CAKE ||
            context.getSystemService(NotificationManager::class.java)?.canUseFullScreenIntent() == true
        val notification = NotificationCompat.Builder(context, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_stat_assistant)
            .setContentTitle(context.getString(R.string.assistant_wake_title))
            .setContentText(context.getString(R.string.assistant_wake_text))
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setCategory(NotificationCompat.CATEGORY_REMINDER)
            .setContentIntent(panel)
            .setAutoCancel(true)
            .setTimeoutAfter(30_000)
            .apply { if (canFullScreen) setFullScreenIntent(panel, true) }
            .build()
        val manager = NotificationManagerCompat.from(context)
        if (!manager.areNotificationsEnabled()) {
            // Sem notificações (POST_NOTIFICATIONS negada ou canal desligado): não há superfície
            // visual neste caso, e o app não pede permissão a partir do segundo plano. A interação
            // por voz segue (a resposta é falada); o painel aparece ao abrir o app.
            Log.w(TAG, "painel da wake word sem superfície: notificações desligadas para o app (POST_NOTIFICATIONS)")
            return
        }
        try {
            manager.notify(NOTIFICATION_ID, notification)
        } catch (e: SecurityException) {
            Log.w(TAG, "Sem permissão para notificar", e)
        }
    }

    fun cancel(context: Context) {
        NotificationManagerCompat.from(context).cancel(NOTIFICATION_ID)
    }

    private fun ensureChannel(context: Context) {
        NotificationManagerCompat.from(context).createNotificationChannel(
            NotificationChannelCompat.Builder(CHANNEL_ID, NotificationManagerCompat.IMPORTANCE_HIGH)
                .setName(context.getString(R.string.assistant_wake_channel))
                .setShowBadge(false)
                .setSound(null, null)
                .setVibrationEnabled(false)
                .build(),
        )
    }
}
