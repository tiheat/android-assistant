package com.tiago.androidassistant.service

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ListeningPolicyTest {

    @Test
    fun `restaura so com o modo ligado e o microfone permitido`() {
        assertTrue(ListeningPolicy.shouldRestore(alwaysListening = true, hasMicPermission = true))
        assertFalse(ListeningPolicy.shouldRestore(alwaysListening = true, hasMicPermission = false))
        assertFalse(ListeningPolicy.shouldRestore(alwaysListening = false, hasMicPermission = true))
    }

    @Test
    fun `tirar dos recentes para so a escuta sob demanda`() {
        assertTrue(ListeningPolicy.stopOnTaskRemoved(alwaysListening = false))
        assertFalse(ListeningPolicy.stopOnTaskRemoved(alwaysListening = true))
    }

    @Test
    fun `tenta de novo com espera dobrando ate o teto`() {
        val delays = (0..7).map { ListeningPolicy.retryDelayMs(alwaysListening = true, stoppedByUser = false, attempt = it) }
        assertEquals(listOf(30_000L, 60_000L, 120_000L, 240_000L, 480_000L, 600_000L, 600_000L, 600_000L), delays)
        assertEquals(600_000L, ListeningPolicy.retryDelayMs(true, false, attempt = 1_000))
    }

    @Test
    fun `nao tenta de novo sob demanda nem depois de Parar`() {
        assertNull(ListeningPolicy.retryDelayMs(alwaysListening = false, stoppedByUser = false, attempt = 0))
        assertNull(ListeningPolicy.retryDelayMs(alwaysListening = true, stoppedByUser = true, attempt = 0))
    }
}
