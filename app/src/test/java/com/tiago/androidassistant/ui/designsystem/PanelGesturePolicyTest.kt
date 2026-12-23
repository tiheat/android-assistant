package com.tiago.androidassistant.ui.designsystem

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PanelGesturePolicyTest {

    @Test
    fun `progresso e o arraste sobre 220 dp limitado a 0 e 1`() {
        assertEquals(0f, PanelGesturePolicy.progress(-30f), 0f)
        assertEquals(0f, PanelGesturePolicy.progress(0f), 0f)
        assertEquals(0.5f, PanelGesturePolicy.progress(110f), 1e-4f)
        assertEquals(1f, PanelGesturePolicy.progress(400f), 0f)
    }

    @Test
    fun `abre com 96 dp ou fling de 600 dp por segundo`() {
        assertFalse(PanelGesturePolicy.shouldOpen(95f, 599f))
        assertTrue(PanelGesturePolicy.shouldOpen(96f, 0f))
        assertTrue(PanelGesturePolicy.shouldOpen(10f, 600f))
        assertFalse(PanelGesturePolicy.shouldOpen(0f, -900f))
    }

    @Test
    fun `escala e scrim acompanham o progresso`() {
        assertEquals(1f, PanelGesturePolicy.scale(0f), 1e-4f)
        assertEquals(0.96f, PanelGesturePolicy.scale(1f), 1e-4f)
        assertEquals(0.38f, PanelGesturePolicy.scrimAlpha(0f), 1e-4f)
        assertEquals(0.24f, PanelGesturePolicy.scrimAlpha(1f), 1e-4f)
        assertEquals(0.31f, PanelGesturePolicy.scrimAlpha(0.5f), 1e-4f)
    }
}
