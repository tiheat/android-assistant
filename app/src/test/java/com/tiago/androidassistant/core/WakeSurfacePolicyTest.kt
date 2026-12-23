package com.tiago.androidassistant.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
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

    @Test
    fun `religa so sendo o assistente e sem servico ativo`() {
        assertTrue(VoiceRebindPolicy.shouldRequest(voiceServiceActive = false, assistantRoleHeld = true, nowMs = 0, lastRequestMs = null))
        assertFalse(VoiceRebindPolicy.shouldRequest(voiceServiceActive = true, assistantRoleHeld = true, nowMs = 0, lastRequestMs = null))
        assertFalse(VoiceRebindPolicy.shouldRequest(voiceServiceActive = false, assistantRoleHeld = false, nowMs = 0, lastRequestMs = null))
    }

    @Test
    fun `no maximo um pedido de religamento por intervalo`() {
        val min = VoiceRebindPolicy.MIN_INTERVAL_MS
        assertFalse(VoiceRebindPolicy.shouldRequest(false, true, nowMs = 10_000 + min - 1, lastRequestMs = 10_000))
        assertTrue(VoiceRebindPolicy.shouldRequest(false, true, nowMs = 10_000 + min, lastRequestMs = 10_000))
    }
}
