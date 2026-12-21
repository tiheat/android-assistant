package com.tiago.androidassistant.audio.tts

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class SentenceChunkerTest {

    private lateinit var chunker: SentenceChunker

    @Before
    fun setUp() {
        chunker = SentenceChunker()
    }

    @Test
    fun `splits multiple sentences in a single delta`() {
        assertEquals(
            listOf("Olá.", "Tudo bem?", "Sim!"),
            chunker.append("Olá. Tudo bem? Sim!"),
        )
        assertNull(chunker.flush())
    }

    @Test
    fun `closes sentence when punctuation arrives in another chunk`() {
        assertTrue(chunker.append("Olá").isEmpty())
        assertEquals(listOf("Olá."), chunker.append("."))
        assertTrue(chunker.append(" Tudo").isEmpty())
        assertEquals(listOf("Tudo bem!"), chunker.append(" bem!"))
        assertTrue(chunker.append(" Sério").isEmpty())
        assertEquals(listOf("Sério?"), chunker.append("?"))
        assertNull(chunker.flush())
    }

    @Test
    fun `does not split decimals`() {
        assertTrue(chunker.append("O valor é 3.").isEmpty())
        assertEquals(listOf("O valor é 3.14."), chunker.append("14."))
        assertNull(chunker.flush())

        assertTrue(chunker.append("Pi é 3.14").isEmpty())
        assertEquals("Pi é 3.14", chunker.flush())
    }

    @Test
    fun `does not split common abbreviations or initials`() {
        assertEquals(
            listOf("O Sr. Silva chegou."),
            chunker.append("O Sr. Silva chegou."),
        )
        assertTrue(chunker.append("Fale com o Dr.").isEmpty())
        assertEquals(listOf("Fale com o Dr. João."), chunker.append(" João."))

        assertEquals(
            listOf("A Sra. Ana e a Dra. Bia vieram."),
            chunker.append("A Sra. Ana e a Dra. Bia vieram."),
        )
        assertTrue(chunker.append("Café, pão, etc.").isEmpty())
        assertEquals("Café, pão, etc.", chunker.flush())

        assertEquals(
            listOf("J. K. Rowling escreveu."),
            chunker.append("J. K. Rowling escreveu."),
        )
    }

    @Test
    fun `splits on ellipsis in unicode and ascii`() {
        assertEquals(listOf("Espera…"), chunker.append("Espera…"))
        assertEquals(
            listOf("Espera…", "Ainda vou!"),
            chunker.append("Espera… Ainda vou!"),
        )
        assertEquals(
            listOf("Hmm...", "Tá."),
            chunker.append("Hmm... Tá."),
        )
        assertTrue(chunker.append("Calma").isEmpty())
        assertEquals(listOf("Calma…"), chunker.append("…"))
    }

    @Test
    fun `splits on newline`() {
        assertEquals(listOf("Linha um"), chunker.append("Linha um\nLinha dois"))
        assertEquals("Linha dois", chunker.flush())
        assertEquals(listOf("Olá"), chunker.append("Olá\n"))
        assertEquals(
            listOf("Primeira", "Segunda"),
            chunker.append("Primeira\n\nSegunda\n"),
        )
    }

    @Test
    fun `keeps closing quotes with the sentence`() {
        assertEquals(
            listOf("Ele disse \"Oi!\"", "Depois saiu."),
            chunker.append("Ele disse \"Oi!\" Depois saiu."),
        )
    }

    @Test
    fun `flush returns remainder without final punctuation and clears buffer`() {
        assertTrue(chunker.append("sem pontuação").isEmpty())
        assertEquals("sem pontuação", chunker.flush())
        assertNull(chunker.flush())
    }

    @Test
    fun `ignores empty and whitespace only input`() {
        assertTrue(chunker.append("").isEmpty())
        assertTrue(chunker.append("   ").isEmpty())
        assertTrue(chunker.append("\n \n").isEmpty())
        assertNull(chunker.flush())

        assertEquals(listOf("Oi!"), chunker.append("   Oi!   "))
        assertNull(chunker.flush())
    }
}
