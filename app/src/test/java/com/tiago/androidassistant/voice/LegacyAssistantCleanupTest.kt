package com.tiago.androidassistant.voice

import android.content.pm.PackageManager.COMPONENT_ENABLED_STATE_DEFAULT
import android.content.pm.PackageManager.COMPONENT_ENABLED_STATE_DISABLED
import android.content.pm.PackageManager.COMPONENT_ENABLED_STATE_ENABLED
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class LegacyAssistantCleanupTest {

    private class FakeStates(initial: Map<String, Int>, private val refuse: Set<String> = emptySet()) : ComponentStates {
        val states = initial.toMutableMap()
        val writes = mutableListOf<Pair<String, Int>>()
        override fun get(component: String) = states[component] ?: COMPONENT_ENABLED_STATE_DEFAULT
        override fun set(component: String, state: Int): Boolean {
            if (component in refuse) return false
            writes += component to state
            states[component] = state
            return true
        }
    }

    private val vis = AssistantInteractionService::class.java.name
    private val rec = AssistantRecognitionService::class.java.name

    @Test
    fun `ate o Android 11 ENABLED explicito volta a DEFAULT para valer o manifest`() {
        assertEquals(COMPONENT_ENABLED_STATE_DEFAULT, LegacyAssistantCleanup.targetState(supported = false, current = COMPONENT_ENABLED_STATE_ENABLED))
        assertNull(LegacyAssistantCleanup.targetState(supported = false, current = COMPONENT_ENABLED_STATE_DEFAULT))
        assertNull(LegacyAssistantCleanup.targetState(supported = false, current = COMPONENT_ENABLED_STATE_DISABLED))
    }

    @Test
    fun `no Android 12+ nunca mexe`() {
        for (state in listOf(COMPONENT_ENABLED_STATE_DEFAULT, COMPONENT_ENABLED_STATE_ENABLED, COMPONENT_ENABLED_STATE_DISABLED)) {
            assertNull(LegacyAssistantCleanup.targetState(supported = true, current = state))
        }
        val states = FakeStates(mapOf(vis to COMPONENT_ENABLED_STATE_ENABLED))
        assertEquals(emptyList<String>(), LegacyAssistantCleanup.apply(supported = true, states = states))
        assertTrue(states.writes.isEmpty())
    }

    @Test
    fun `reseta so os componentes com estado explicito ligado (sobra do religamento antigo)`() {
        val states = FakeStates(mapOf(vis to COMPONENT_ENABLED_STATE_ENABLED, rec to COMPONENT_ENABLED_STATE_DEFAULT))
        assertEquals(listOf(vis), LegacyAssistantCleanup.apply(supported = false, states = states))
        assertEquals(listOf(vis to COMPONENT_ENABLED_STATE_DEFAULT), states.writes)
        // idempotente
        assertEquals(emptyList<String>(), LegacyAssistantCleanup.apply(supported = false, states = states))
    }

    @Test
    fun `cobre os tres componentes de assistente e informa recusa do sistema`() {
        assertEquals(3, LegacyAssistantCleanup.COMPONENTS.size)
        val all = LegacyAssistantCleanup.COMPONENTS.associateWith { COMPONENT_ENABLED_STATE_ENABLED }
        val states = FakeStates(all, refuse = setOf(rec))
        assertEquals(LegacyAssistantCleanup.COMPONENTS - rec, LegacyAssistantCleanup.apply(supported = false, states = states))
    }

    @Test
    fun `detecta o stub como reconhecedor padrao nas formas curta e longa`() {
        // applicationId (com.tiago.lume) ≠ package das classes (com.tiago.androidassistant): o sistema grava a forma longa.
        val stub = "com.tiago.lume/com.tiago.androidassistant.voice.AssistantRecognitionService"
        assertTrue(LegacyAssistantCleanup.recognizerIsStub(stub, stub))
        // A forma curta só vale quando a classe começa pelo applicationId.
        val sameRoot = "com.tiago.lume/com.tiago.lume.voice.AssistantRecognitionService"
        assertTrue(LegacyAssistantCleanup.recognizerIsStub("com.tiago.lume/.voice.AssistantRecognitionService", sameRoot))
        assertFalse(LegacyAssistantCleanup.recognizerIsStub("com.google.android.tts/com.google.android.apps.speech.tts.googletts.service.GoogleTTSRecognitionService", stub))
        assertFalse(LegacyAssistantCleanup.recognizerIsStub(null, stub))
        assertFalse(LegacyAssistantCleanup.recognizerIsStub("", stub))
        assertFalse(LegacyAssistantCleanup.recognizerIsStub("lixo", stub))
    }
}
