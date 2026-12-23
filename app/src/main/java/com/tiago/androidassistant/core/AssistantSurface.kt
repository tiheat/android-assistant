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

/** Resultado da política de religamento do serviço de voz (também vai para o log de diagnóstico). */
enum class VoiceRebindDecision {
    /** Pedir o religamento (alternar o estado declarado do componente). */
    REQUEST,

    /** Android sem suporte ao app como assistente digital (< 12): o componente fica desligado. */
    SKIP_UNSUPPORTED,

    /** Serviço de voz já vinculado: nada a religar. */
    SKIP_ACTIVE,

    /** O app não é o assistente digital: religar não adianta. */
    SKIP_NOT_ASSISTANT,

    /** Tela do app ou painel visível: religar derrubaria a sessão aberta. */
    SKIP_SESSION_VISIBLE,

    /** Processo subiu há pouco: o sistema ainda pode estar vinculando sozinho (boot lento). */
    SKIP_STARTUP_GRACE,

    /** Já houve um pedido há menos de [VoiceRebindPolicy.MIN_INTERVAL_MS]. */
    SKIP_RATE_LIMIT,
}

/**
 * Quando pedir ao sistema para religar o serviço de voz. Só sob evidência: a wake word disparou,
 * o app é o assistente, o serviço segue sem vínculo depois de [STARTUP_GRACE_MS] do processo no
 * ar, nenhuma tela do app/painel está visível e no máximo um pedido por [MIN_INTERVAL_MS] (cada
 * pedido gera `PACKAGE_CHANGED` e derruba/refaz a conexão).
 */
object VoiceRebindPolicy {
    const val MIN_INTERVAL_MS = 15_000L

    /** Tempo que o sistema tem para vincular o serviço sozinho depois de o processo subir. */
    const val STARTUP_GRACE_MS = 30_000L

    fun decide(
        supported: Boolean,
        voiceServiceActive: Boolean,
        assistantRoleHeld: Boolean,
        sessionVisible: Boolean,
        processUptimeMs: Long,
        nowMs: Long,
        lastRequestMs: Long?,
        startupGraceMs: Long = STARTUP_GRACE_MS,
        minIntervalMs: Long = MIN_INTERVAL_MS,
    ): VoiceRebindDecision = when {
        !supported -> VoiceRebindDecision.SKIP_UNSUPPORTED
        voiceServiceActive -> VoiceRebindDecision.SKIP_ACTIVE
        !assistantRoleHeld -> VoiceRebindDecision.SKIP_NOT_ASSISTANT
        sessionVisible -> VoiceRebindDecision.SKIP_SESSION_VISIBLE
        processUptimeMs < startupGraceMs -> VoiceRebindDecision.SKIP_STARTUP_GRACE
        lastRequestMs != null && nowMs - lastRequestMs < minIntervalMs -> VoiceRebindDecision.SKIP_RATE_LIMIT
        else -> VoiceRebindDecision.REQUEST
    }
}
