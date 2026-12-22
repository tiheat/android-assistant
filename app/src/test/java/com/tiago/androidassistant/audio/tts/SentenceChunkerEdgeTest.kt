package com.tiago.androidassistant.audio.tts

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class SentenceChunkerEdgeTest {

    private lateinit var chunker: SentenceChunker

    @Before
    fun setUp() {
        chunker = SentenceChunker()
    }

    @Test
    fun `trata crlf e cr como quebra de linha unica`() {
        val sentences = chunker.append("Linha um\r\nLinha dois\rLinha três")
        assertEquals(listOf("Linha um", "Linha dois"), sentences)
        assertEquals("Linha três", chunker.flush())
    }

    @Test
    fun `mantem fecha parenteses e colchetes junto da frase`() {
        assertEquals(
            listOf("Isso (sim.)", "Tudo [ok!]", "Fim?"),
            chunker.append("Isso (sim.) Tudo [ok!] Fim?"),
        )
        assertEquals(null, chunker.flush())
    }

    @Test
    fun `ponto apos numero segura como decimal pendente e quebra se nao vier digito`() {
        assertTrue(chunker.append("Custa 3.").isEmpty())
        assertEquals(listOf("Custa 3.", "Pronto."), chunker.append(" Pronto."))
        assertEquals(null, chunker.flush())
    }

    @Test
    fun `reticencias no meio de token nao quebram`() {
        assertTrue(chunker.append("Isso é...tipo assim").isEmpty())
        assertEquals("Isso é...tipo assim", chunker.flush())
    }

    @Test
    fun `pontuacao colada em letra nao quebra no meio do token`() {
        assertTrue(chunker.append("Oi!Tudo").isEmpty())
        assertEquals("Oi!Tudo", chunker.flush())
    }

    @Test
    fun `abreviacoes sao reconhecidas sem diferenciar maiusculas`() {
        assertEquals(
            listOf("Falei com o DR. Silva."),
            chunker.append("Falei com o DR. Silva."),
        )
        assertEquals(
            listOf("Segundo a PROF. Ana."),
            chunker.append("Segundo a PROF. Ana."),
        )
        assertEquals(null, chunker.flush())
    }
}
