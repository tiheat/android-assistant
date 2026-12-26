package com.tiago.androidassistant.service

import com.tiago.androidassistant.data.ListeningMode
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Modo "Com o app aberto" (issue #95): começa ao abrir e para ao sair do Lume. */
class AppOpenPolicyTest {
    @Test
    fun `so o modo com o app aberto liga ao abrir, com microfone e sem sessao`() {
        assertTrue(AppOpenPolicy.shouldStart(ListeningMode.APP_OPEN, hasMicPermission = true, sessionActive = false))
        assertFalse(AppOpenPolicy.shouldStart(ListeningMode.APP_OPEN, hasMicPermission = false, sessionActive = false))
        assertFalse("já ouvindo", AppOpenPolicy.shouldStart(ListeningMode.APP_OPEN, hasMicPermission = true, sessionActive = true))
        assertFalse(AppOpenPolicy.shouldStart(ListeningMode.OFF, hasMicPermission = true, sessionActive = false))
        assertFalse("o Sempre é restaurado pelo serviço", AppOpenPolicy.shouldStart(ListeningMode.ALWAYS, hasMicPermission = true, sessionActive = false))
    }

    @Test
    fun `so o modo com o app aberto para ao sair, e girar a tela nao conta`() {
        assertTrue(AppOpenPolicy.shouldStopOnLeave(ListeningMode.APP_OPEN, changingConfigurations = false))
        assertFalse(AppOpenPolicy.shouldStopOnLeave(ListeningMode.APP_OPEN, changingConfigurations = true))
        assertFalse(AppOpenPolicy.shouldStopOnLeave(ListeningMode.ALWAYS, changingConfigurations = false))
        assertFalse(AppOpenPolicy.shouldStopOnLeave(ListeningMode.OFF, changingConfigurations = false))
    }

    @Test
    fun `modo vem das duas chaves com o sempre ligado tendo prioridade`() {
        assertEquals(ListeningMode.ALWAYS, ListeningMode.of(always = true, appOpen = true))
        assertEquals(ListeningMode.APP_OPEN, ListeningMode.of(always = false, appOpen = true))
        assertEquals(ListeningMode.OFF, ListeningMode.of(always = false, appOpen = false))
    }
}
