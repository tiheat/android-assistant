package com.tiago.androidassistant.audio.stt

import org.junit.Assert.assertEquals
import org.junit.Test

class WhisperTextTest {

    @Test
    fun `frase normal fica intacta`() {
        assertEquals(
            "Qual vai ser a previsão do tempo amanhã em São Paulo?",
            cleanWhisperText("Qual vai ser a previsão do tempo amanhã em São Paulo?"),
        )
    }

    @Test
    fun `trim nas pontas`() {
        assertEquals("Liga a luz da sala.", cleanWhisperText("  Liga a luz da sala.\n"))
    }

    @Test
    fun `so tag vira vazio`() {
        assertEquals("", cleanWhisperText("[música]"))
        assertEquals("", cleanWhisperText(" [BLANK_AUDIO] "))
        assertEquals("", cleanWhisperText("[Música] [Aplausos]"))
    }

    @Test
    fun `tag mais fala mantem so a fala`() {
        assertEquals("Liga a luz da sala.", cleanWhisperText("[música] Liga a luz da sala."))
        assertEquals("Liga a luz da sala.", cleanWhisperText("Liga a luz da sala [música]."))
        assertEquals("Liga a luz e toca música.", cleanWhisperText("Liga a luz [BLANK_AUDIO] e toca música."))
    }

    @Test
    fun `parenteses sao removidos`() {
        assertEquals("", cleanWhisperText("(música)"))
        assertEquals("Bom dia!", cleanWhisperText("(risos) Bom dia!"))
    }

    @Test
    fun `pontuacao solta vira vazio`() {
        assertEquals("", cleanWhisperText("..."))
        assertEquals("", cleanWhisperText(" , . ! ? "))
        assertEquals("", cleanWhisperText("[música]."))
        assertEquals("", cleanWhisperText("♪ ♪"))
    }

    @Test
    fun `string vazia continua vazia`() {
        assertEquals("", cleanWhisperText(""))
        assertEquals("", cleanWhisperText("   "))
    }

    @Test
    fun `numero sozinho e fala`() {
        assertEquals("42", cleanWhisperText("42"))
    }

    @Test
    fun `musica como palavra nao e removida`() {
        assertEquals("coloca uma música tranquila", cleanWhisperText("coloca uma música tranquila"))
    }
}
