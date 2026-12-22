package com.tiago.androidassistant.core

/**
 * Superfície visual de uma interação iniciada pela wake word (o app pode estar em segundo
 * plano ou com a tela bloqueada). A invocação pelo sistema já abre a sua própria superfície.
 */
fun interface AssistantSurface {
    /** "Hey Jarvis" detectado: mostrar o painel do assistente. Não pode bloquear. */
    fun showForWake()

    companion object {
        val None = AssistantSurface { }
    }
}

/** Como mostrar o painel quando a wake word dispara. */
enum class WakeSurfaceAction {
    /** App já visível (tela principal ou painel): a própria tela mostra o estado. */
    NONE,

    /** `VoiceInteractionService.showSession()`: caminho documentado, vale sobre a tela bloqueada. */
    SHOW_SESSION,

    /**
     * O app é o assistente digital, mas o sistema perdeu a conexão com o serviço de voz (ex.:
     * depois de uma parada forçada): pede o religamento, espera o serviço e abre a sessão.
     */
    REBIND_THEN_SHOW_SESSION,

    /** Sem sessão, mas com "Aparecer sobre outros apps": abre o painel direto. */
    START_ACTIVITY,

    /** Notificação com full-screen intent: abre com a tela bloqueada/apagada; heads-up com o aparelho em uso. */
    FULL_SCREEN_NOTIFICATION,
}

object WakeSurfacePolicy {
    fun decide(
        appVisible: Boolean,
        voiceServiceActive: Boolean,
        assistantRoleHeld: Boolean = false,
        canStartActivity: Boolean = false,
    ): WakeSurfaceAction = when {
        appVisible -> WakeSurfaceAction.NONE
        voiceServiceActive -> WakeSurfaceAction.SHOW_SESSION
        assistantRoleHeld -> WakeSurfaceAction.REBIND_THEN_SHOW_SESSION
        else -> fallback(canStartActivity)
    }

    /** Quando a sessão não abre (ou o serviço não volta a tempo). */
    fun fallback(canStartActivity: Boolean): WakeSurfaceAction =
        if (canStartActivity) WakeSurfaceAction.START_ACTIVITY else WakeSurfaceAction.FULL_SCREEN_NOTIFICATION
}

/**
 * Quando pedir ao sistema para religar o serviço de voz: só sendo o assistente, sem serviço
 * ativo, e no máximo um pedido por [minIntervalMs] (cada pedido derruba e refaz a conexão).
 */
object VoiceRebindPolicy {
    const val MIN_INTERVAL_MS = 15_000L

    fun shouldRequest(
        voiceServiceActive: Boolean,
        assistantRoleHeld: Boolean,
        nowMs: Long,
        lastRequestMs: Long?,
        minIntervalMs: Long = MIN_INTERVAL_MS,
    ): Boolean = !voiceServiceActive && assistantRoleHeld &&
        (lastRequestMs == null || nowMs - lastRequestMs >= minIntervalMs)
}
