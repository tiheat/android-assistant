package com.tiago.androidassistant.voice

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AppVisibilityTest {

    @Test
    fun `conta telas visiveis e nunca fica negativo`() {
        try {
            // Zera qualquer estado herdado de outro teste do mesmo processo.
            repeat(64) { AppVisibility.onStop() }
            assertFalse(AppVisibility.isVisible)

            AppVisibility.onStart()
            assertTrue(AppVisibility.isVisible)
            AppVisibility.onStart()
            assertTrue(AppVisibility.isVisible)
            AppVisibility.onStop()
            assertTrue("ainda há uma tela visível", AppVisibility.isVisible)
            AppVisibility.onStop()
            assertFalse(AppVisibility.isVisible)
            AppVisibility.onStop()
            assertFalse("não fica negativo", AppVisibility.isVisible)
        } finally {
            repeat(64) { AppVisibility.onStop() }
        }
    }
}
