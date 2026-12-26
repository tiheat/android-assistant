package com.tiago.androidassistant.audio.wake

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Port Kotlin do micro_frontend × pymicro-features 2.0.2 (golden do `tools/wakeword/golden.py`):
 * tolerância **zero** — as features uint16 têm de ser idênticas, frame a frame, e as entradas
 * int8 do modelo também.
 */
class MicroFrontendTest {

    private fun features(pcm: ShortArray, frontend: MicroFrontend = MicroFrontend()): IntArray {
        val out = ArrayList<Int>()
        val buf = IntArray(MicroFrontend.CHANNELS)
        var pos = 0
        // Igual ao generate_features_for_clip: o último bloco que fecha exatamente no fim não entra.
        while (pos + MicroFrontend.STEP < pcm.size) {
            if (frontend.processStep(pcm, pos, buf)) out.addAll(buf.toList())
            pos += MicroFrontend.STEP
        }
        return out.toIntArray()
    }

    @Test
    fun `features batem bit a bit com o pymicro-features`() {
        assertTrue(MwwGolden.clips.size >= 6)
        for (clip in MwwGolden.clips) {
            val got = features(MwwGolden.pcm(clip))
            assertEquals("${clip.name}: frames", clip.frames, got.size / MicroFrontend.CHANNELS)
            val firstDiff = got.indices.firstOrNull { got[it] != clip.features[it] }
            assertEquals(
                "${clip.name}: primeira feature diferente (frame ${firstDiff?.div(40)}, canal ${firstDiff?.rem(40)})",
                null,
                firstDiff,
            )
        }
    }

    @Test
    fun `quantizacao da entrada bate com a do microWakeWord`() {
        for (clip in MwwGolden.clips) {
            val f = clip.features
            val n = (clip.frames / 3) * 3 * MicroFrontend.CHANNELS
            val q = ByteArray(n) { MicroWakeWordDetector.quantize(f[it]) }
            assertArrayEquals(clip.name, clip.inputs, q)
        }
    }

    @Test
    fun `reset volta ao estado inicial`() {
        val clip = MwwGolden.clips.first()
        val pcm = MwwGolden.pcm(clip)
        val frontend = MicroFrontend()
        features(pcm, frontend)
        frontend.reset()
        assertArrayEquals(clip.features, features(pcm, frontend))
    }

    @Test
    fun `quantizacao satura em vez de dar a volta`() {
        assertEquals(127.toByte(), MicroWakeWordDetector.quantize(0xFFFF))
        assertEquals((-128).toByte(), MicroWakeWordDetector.quantize(0))
    }
}
