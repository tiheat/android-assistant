package com.tiago.androidassistant.core

import org.junit.Assert.assertEquals
import org.junit.Test

class WakeSurfacePolicyTest {
    @Test
    fun `app visivel nao abre painel por cima`() {
        for (active in listOf(true, false)) for (role in listOf(true, false)) for (overlay in listOf(true, false)) {
            assertEquals(WakeSurfaceAction.NONE, WakeSurfacePolicy.decide(true, active, role, overlay))
        }
    }

    @Test
    fun `fora da tela usa a sessao do assistente quando o servico de voz esta ativo`() {
        assertEquals(WakeSurfaceAction.SHOW_SESSION, WakeSurfacePolicy.decide(appVisible = false, voiceServiceActive = true))
        assertEquals(
            WakeSurfaceAction.SHOW_SESSION,
            WakeSurfacePolicy.decide(appVisible = false, voiceServiceActive = true, assistantRoleHeld = true, canStartActivity = true),
        )
    }

    @Test
    fun `assistente com o servico de voz desvinculado religa antes de abrir a sessao`() {
        // Regressão do A32: papel de assistente mantido, mas mService=null depois de parada forçada.
        assertEquals(
            WakeSurfaceAction.REBIND_THEN_SHOW_SESSION,
            WakeSurfacePolicy.decide(appVisible = false, voiceServiceActive = false, assistantRoleHeld = true),
        )
    }

    @Test
    fun `sem o papel abre direto com sobreposicao ou cai na notificacao`() {
        assertEquals(
            WakeSurfaceAction.START_ACTIVITY,
            WakeSurfacePolicy.decide(appVisible = false, voiceServiceActive = false, assistantRoleHeld = false, canStartActivity = true),
        )
        assertEquals(
            WakeSurfaceAction.FULL_SCREEN_NOTIFICATION,
            WakeSurfacePolicy.decide(appVisible = false, voiceServiceActive = false),
        )
    }

    @Test
    fun `fallback quando a sessao nao abre`() {
        assertEquals(WakeSurfaceAction.START_ACTIVITY, WakeSurfacePolicy.fallback(canStartActivity = true))
        assertEquals(WakeSurfaceAction.FULL_SCREEN_NOTIFICATION, WakeSurfacePolicy.fallback(canStartActivity = false))
    }

    private fun rebind(
        supported: Boolean = true,
        active: Boolean = false,
        role: Boolean = true,
        visible: Boolean = false,
        uptimeMs: Long = VoiceRebindPolicy.STARTUP_GRACE_MS,
        nowMs: Long = 100_000,
        lastRequestMs: Long? = null,
    ) = VoiceRebindPolicy.decide(supported, active, role, visible, uptimeMs, nowMs, lastRequestMs)

    @Test
    fun `religa so sob evidencia - assistente, sem servico, fora da tela e apos a carencia`() {
        assertEquals(VoiceRebindDecision.REQUEST, rebind())
    }

    @Test
    fun `nao religa com o servico ativo ou sem o papel`() {
        assertEquals(VoiceRebindDecision.SKIP_ACTIVE, rebind(active = true))
        assertEquals(VoiceRebindDecision.SKIP_NOT_ASSISTANT, rebind(role = false))
    }

    @Test
    fun `nunca religa antes do Android 12 - componente desligado no manifest`() {
        for (active in listOf(true, false)) for (role in listOf(true, false)) {
            assertEquals(VoiceRebindDecision.SKIP_UNSUPPORTED, rebind(supported = false, active = active, role = role))
        }
    }

    @Test
    fun `nunca religa com tela do app ou painel visivel - derrubaria a sessao`() {
        assertEquals(VoiceRebindDecision.SKIP_SESSION_VISIBLE, rebind(visible = true))
        assertEquals(VoiceRebindDecision.SKIP_SESSION_VISIBLE, rebind(visible = true, uptimeMs = 0))
    }

    @Test
    fun `da tempo ao sistema de vincular sozinho depois de o processo subir`() {
        val grace = VoiceRebindPolicy.STARTUP_GRACE_MS
        assertEquals(30_000L, grace)
        assertEquals(VoiceRebindDecision.SKIP_STARTUP_GRACE, rebind(uptimeMs = 0))
        assertEquals(VoiceRebindDecision.SKIP_STARTUP_GRACE, rebind(uptimeMs = grace - 1))
        assertEquals(VoiceRebindDecision.REQUEST, rebind(uptimeMs = grace))
        // boot lento: 5 s depois de subir (o gatilho antigo) não força PACKAGE_CHANGED
        assertEquals(VoiceRebindDecision.SKIP_STARTUP_GRACE, rebind(uptimeMs = 5_000))
    }

    @Test
    fun `no maximo um pedido de religamento por intervalo`() {
        val min = VoiceRebindPolicy.MIN_INTERVAL_MS
        assertEquals(15_000L, min)
        assertEquals(VoiceRebindDecision.SKIP_RATE_LIMIT, rebind(nowMs = 100_000 + min - 1, lastRequestMs = 100_000))
        assertEquals(VoiceRebindDecision.REQUEST, rebind(nowMs = 100_000 + min, lastRequestMs = 100_000))
    }

    @Test
    fun `carencia e intervalo sao configuraveis`() {
        assertEquals(
            VoiceRebindDecision.REQUEST,
            VoiceRebindPolicy.decide(true, false, true, false, processUptimeMs = 0, nowMs = 0, lastRequestMs = null, startupGraceMs = 0),
        )
    }
}
