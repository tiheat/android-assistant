package com.tiago.androidassistant.llm

import org.junit.Assert.assertEquals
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
}
