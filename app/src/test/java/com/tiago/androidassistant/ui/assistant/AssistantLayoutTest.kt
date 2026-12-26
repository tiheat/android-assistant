package com.tiago.androidassistant.ui.assistant

import androidx.compose.ui.unit.dp
import com.tiago.androidassistant.core.AssistantState
import com.tiago.androidassistant.ui.designsystem.LumeSizes
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Limites por altura disponível da principal (ADR 0029, issue #83), com os tokens do DS. */
class AssistantLayoutTest {

    private val sizes = LumeSizes()

    @Test
    fun `tokens documentados`() {
        assertEquals(480.dp, sizes.compactHeight)
        assertEquals(600.dp, sizes.typingRoomyHeight)
    }

    @Test
    fun `lado a lado so abaixo da altura compacta`() {
        assertTrue(AssistantLayout.sideBySide(479.dp, sizes.compactHeight))
        assertFalse(AssistantLayout.sideBySide(480.dp, sizes.compactHeight))
        assertFalse(AssistantLayout.sideBySide(800.dp, sizes.compactHeight))
    }

    @Test
    fun `teclado com pouca altura livre esconde os secundarios`() {
        // Celular em retrato com teclado: ~520 dp livres.
        assertTrue(AssistantLayout.hideSecondary(typing = true, sideBySide = false, availableHeight = 520.dp, roomyHeight = sizes.typingRoomyHeight))
        assertTrue(AssistantLayout.hideSecondary(true, false, 599.dp, sizes.typingRoomyHeight))
    }

    @Test
    fun `teclado com altura folgada mantem os secundarios`() {
        // Tablet em retrato com teclado: ~880 dp livres.
        assertFalse(AssistantLayout.hideSecondary(true, false, 600.dp, sizes.typingRoomyHeight))
        assertFalse(AssistantLayout.hideSecondary(true, false, 880.dp, sizes.typingRoomyHeight))
    }

    @Test
    fun `sem teclado ou lado a lado nunca esconde`() {
        assertFalse(AssistantLayout.hideSecondary(false, false, 300.dp, sizes.typingRoomyHeight))
        assertFalse(AssistantLayout.hideSecondary(true, true, 200.dp, sizes.typingRoomyHeight))
    }

    @Test
    fun `selo do cabecalho sai so ouvindo a wake word`() {
        assertFalse(AssistantPresentation.showHeaderChip(AssistantState.Listening, micDenied = false))
        assertTrue(AssistantPresentation.showHeaderChip(AssistantState.Thinking, micDenied = false))
        assertTrue(AssistantPresentation.showHeaderChip(AssistantState.Confirming(), micDenied = false))
        assertTrue(AssistantPresentation.showHeaderChip(AssistantState.Error("x"), micDenied = false))
        assertTrue(AssistantPresentation.showHeaderChip(AssistantState.Stopped, micDenied = true))
    }
}
