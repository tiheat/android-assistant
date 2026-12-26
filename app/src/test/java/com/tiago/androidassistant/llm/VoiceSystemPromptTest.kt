package com.tiago.androidassistant.llm

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class VoiceSystemPromptTest {

    @Test
    fun `prompt base pede portugues natural texto simples sem markdown nem emojis`() {
        val prompt = VoiceSystemPrompt.BASE
        assertTrue(prompt.contains("português brasileiro"))
        assertTrue(prompt.contains("texto simples"))
        assertTrue(prompt.contains("markdown"))
        assertTrue(prompt.contains("emojis"))
        assertTrue(prompt.contains("asteriscos"))
        assertTrue(prompt.contains("cerquilhas"))
        assertTrue(prompt.contains("blocos de código"))
        assertTrue(prompt.contains("links"))
    }

    @Test
    fun `prompt base traz a identidade Lume no inicio`() {
        val prompt = VoiceSystemPrompt.BASE
        assertTrue(prompt.startsWith("Você se chama Lume"))
        assertTrue(prompt.contains("apresente-se como Lume"))
    }

    @Test
    fun `compose sem prompt do usuario devolve só o base`() {
        assertEquals(VoiceSystemPrompt.BASE, VoiceSystemPrompt.compose(null))
        assertEquals(VoiceSystemPrompt.BASE, VoiceSystemPrompt.compose(""))
        assertEquals(VoiceSystemPrompt.BASE, VoiceSystemPrompt.compose("   \n "))
    }

    @Test
    fun `compose acrescenta prompt personalizado ao base`() {
        val composed = VoiceSystemPrompt.compose("  Seja breve.  ")
        assertTrue(composed.startsWith(VoiceSystemPrompt.BASE))
        assertTrue(composed.endsWith("Seja breve."))
        assertTrue(composed.contains("Instruções adicionais do usuário"))
        assertTrue(composed.indexOf("Lume") < composed.indexOf("Seja breve."))
    }

    @Test
    fun `modo bloqueado com solicitar_desbloqueio instrui a chamar a ferramenta`() {
        val prompt = VoiceSystemPrompt.compose(
            null,
            VoiceSystemPrompt.AgentContext(locked = true, homeAssistant = true, webSearch = true, requestUnlock = true),
        )
        assertTrue(prompt.contains(VoiceSystemPrompt.MODE_LOCKED))
        assertTrue(prompt.contains(VoiceSystemPrompt.LOCKED_REQUEST_UNLOCK))
        assertTrue(prompt.contains("solicitar_desbloqueio"))
        assertFalse(prompt.contains(VoiceSystemPrompt.MODE_UNLOCKED))
    }

    @Test
    fun `modo bloqueado sem a ferramenta, com escrita reversivel e desbloqueado com retomada`() {
        val noTool = VoiceSystemPrompt.compose(null, VoiceSystemPrompt.AgentContext(locked = true, homeAssistant = false, webSearch = false))
        assertTrue(noTool.contains(VoiceSystemPrompt.LOCKED_NO_UNLOCK_TOOL))
        assertFalse(noTool.contains("solicitar_desbloqueio"))

        val writes = VoiceSystemPrompt.compose(
            null,
            VoiceSystemPrompt.AgentContext(locked = true, homeAssistant = true, webSearch = false, requestUnlock = true, lockedReversibleWrites = true),
        )
        assertTrue(writes.contains(VoiceSystemPrompt.MODE_LOCKED_WRITES))
        assertFalse(writes.contains(VoiceSystemPrompt.MODE_LOCKED + "\n"))

        val unlocked = VoiceSystemPrompt.compose("Seja breve.", VoiceSystemPrompt.AgentContext(locked = false, homeAssistant = true, webSearch = true))
        assertTrue(unlocked.contains(VoiceSystemPrompt.MODE_UNLOCKED))
        assertFalse(unlocked.contains(VoiceSystemPrompt.RESUMED_AFTER_UNLOCK))
        assertTrue("instruções do usuário seguem no fim", unlocked.endsWith("Seja breve."))

        val resumed = VoiceSystemPrompt.compose(
            null,
            VoiceSystemPrompt.AgentContext(locked = false, homeAssistant = true, webSearch = true, resumedAfterUnlock = true),
        )
        assertTrue(resumed.contains(VoiceSystemPrompt.RESUMED_AFTER_UNLOCK))
    }
}
