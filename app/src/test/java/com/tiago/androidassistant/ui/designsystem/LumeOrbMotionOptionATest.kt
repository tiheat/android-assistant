package com.tiago.androidassistant.ui.designsystem

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** Parâmetros da opção A aprovada (issue #82, ADR 0009) e coerência dos tokens do movimento do Lume. */
class LumeOrbMotionOptionATest {
    private val m = LumeMotion()

    @Test
    fun `anéis seguem a opção A`() {
        assertEquals(6200, m.ringOuterMs)
        assertEquals(0.18f, m.ringOuterAlphaMin, 0f)
        assertEquals(0.50f, m.ringOuterAlphaMax, 0f)
        assertEquals(0.03f, m.ringOuterRadiusShrink, 0f)
        assertEquals(7400, m.ringInnerMs)
        assertEquals(0.42f, m.ringInnerAlphaMin, 0f)
        assertEquals(0.62f, m.ringInnerAlphaMax, 0f)
        assertEquals(0.03f, m.ringInnerRadiusGrow, 0f)
        assertEquals(0.5f, m.ringInnerPhase, 0f)
    }

    @Test
    fun `arco, respiração e corpo seguem a opção A`() {
        assertEquals(100f, m.ringArcSpanDeg, 0f)
        assertEquals(16000, m.ringArcMs)
        assertEquals(0.62f, m.ringArcPeakAlpha, 0f)
        assertEquals(5200, m.orbBreathMs)
        assertEquals(0.03f, m.orbBreathScale, 0f)
        assertEquals(0.16f, m.orbHaloGrow, 0f)
        assertEquals(0.12f, m.orbHaloAlphaBoost, 0f)
        assertEquals(0.022f, m.bodyWave2Amp, 0f)
        assertEquals(9000, m.bodyWave2Ms)
        assertEquals(0.016f, m.bodyWave3Amp, 0f)
        assertEquals(-13000, m.bodyWave3Ms)
        assertEquals(1.3f, m.bodyWave3Phase, 0f)
        assertEquals(40000, m.bodySpinMs)
    }

    @Test
    fun `alphas base dos anéis são os do desenho estático original`() {
        // O fallback estático (remover animações) usa estes mínimos: anel interno 0,42 e externo 0,18.
        assertEquals(0.42f, m.ringInnerAlphaMin, 0f)
        assertEquals(0.18f, m.ringOuterAlphaMin, 0f)
        assertTrue(m.ringInnerAlphaMax > m.ringInnerAlphaMin && m.ringOuterAlphaMax > m.ringOuterAlphaMin)
        assertTrue(m.ringArcSpanDeg in 1f..359f)
    }
}
