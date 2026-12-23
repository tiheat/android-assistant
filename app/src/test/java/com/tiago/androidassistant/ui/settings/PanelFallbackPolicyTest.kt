package com.tiago.androidassistant.ui.settings

import org.junit.Assert.assertEquals
import org.junit.Test

class PanelFallbackPolicyTest {

    @Test
    fun `sobreposicao so vale ate o Android 14`() {
        assertEquals(FallbackState.ALLOWED, PanelFallbackPolicy.status(33, canDrawOverlays = true, canUseFullScreenIntent = true).overlay)
        assertEquals(FallbackState.BLOCKED, PanelFallbackPolicy.status(34, canDrawOverlays = false, canUseFullScreenIntent = true).overlay)
        assertEquals(FallbackState.NOT_APPLICABLE, PanelFallbackPolicy.status(35, canDrawOverlays = true, canUseFullScreenIntent = true).overlay)
    }

    @Test
    fun `tela cheia so depende de permissao a partir do Android 14`() {
        assertEquals(FallbackState.ALLOWED, PanelFallbackPolicy.status(33, canDrawOverlays = false, canUseFullScreenIntent = false).fullScreen)
        assertEquals(FallbackState.BLOCKED, PanelFallbackPolicy.status(34, canDrawOverlays = false, canUseFullScreenIntent = false).fullScreen)
        assertEquals(FallbackState.ALLOWED, PanelFallbackPolicy.status(35, canDrawOverlays = false, canUseFullScreenIntent = true).fullScreen)
    }
}
