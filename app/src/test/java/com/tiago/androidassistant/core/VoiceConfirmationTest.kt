package com.tiago.androidassistant.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** "Sim"/"não" curto da confirmação por voz e validade do pedido pendente (ADR 0026). */
class VoiceConfirmationTest {

    @Test
    fun `sim curto e variantes confirmam`() {
        for (text in listOf("sim", "Sim.", "SIM!", "pode", "Pode sim.", "sim, por favor", "Confirmo.", "isso", "claro", "ok", "Sim, Lume.")) {
            assertEquals(text, ConfirmationAnswer.YES, VoiceConfirmation.parse(text))
        }
    }

    @Test
    fun `nao e variantes recusam`() {
        for (text in listOf("não", "Não.", "nao", "não, obrigado", "cancela", "Para!", "deixa", "esquece")) {
            assertEquals(text, ConfirmationAnswer.NO, VoiceConfirmation.parse(text))
        }
    }

    @Test
    fun `eco da pergunta, sim e nao juntos, frase longa ou estranha sao ambiguos`() {
        val ambiguous = listOf(
            "Diga sim ou não",
            "Posso executar o comando abrir garagem? Diga sim ou não.",
            "sim não",
            "sim garagem",
            "acho que sim mas na verdade não",
            "Obrigado.",
            "Legendas pela comunidade Amara.org",
            "talvez",
        )
        for (text in ambiguous) {
            val answer = VoiceConfirmation.parse(text)
            assertEquals(text, ConfirmationAnswer.AMBIGUOUS, answer)
            assertFalse(text, answer.approved)
        }
    }

    @Test
    fun `vazio e silencio`() {
        assertEquals(ConfirmationAnswer.SILENCE, VoiceConfirmation.parse(null))
        assertEquals(ConfirmationAnswer.SILENCE, VoiceConfirmation.parse("  "))
        assertEquals(ConfirmationAnswer.SILENCE, VoiceConfirmation.parse("..."))
        assertTrue(ConfirmationAnswer.YES.approved)
        assertFalse(ConfirmationAnswer.SILENCE.approved)
        assertFalse(ConfirmationAnswer.NO.approved)
    }

    @Test
    fun `pendente vale no mesmo periodo ou no seguinte e dentro do prazo`() {
        val pending = PendingUnlock(1, "abre a garagem", "abrir a garagem", lockPeriod = 10, createdAtMs = 1_000, expiresAtMs = 121_000)
        assertTrue("callback antes do USER_PRESENT", pending.matches(5_000, 10))
        assertTrue("USER_PRESENT já contado", pending.matches(5_000, 11))
        assertFalse("tela apagada e desbloqueio: dois períodos depois", pending.matches(5_000, 12))
        assertFalse(pending.matches(5_000, 9))
        assertFalse(pending.matches(5_000, null))
        assertFalse("expirado", pending.matches(121_000, 11))
        assertTrue(pending.isExpired(121_000))
        assertFalse(pending.isExpired(120_999))
    }
}
