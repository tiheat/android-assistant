package com.tiago.androidassistant.ui.settings

import com.tiago.androidassistant.data.TtsEngine
import com.tiago.androidassistant.data.VoicePresets
import com.tiago.androidassistant.data.VoiceSettings
import org.junit.Assert.assertEquals
import org.junit.Test

class VoiceSettingsUiTest {
    @Test
    fun `default voice selects the Lume preset and device engine is first`() {
        assertEquals(0, VoiceSettingsUi.presetIndex(VoiceSettings()))
        assertEquals(listOf(TtsEngine.ANDROID, TtsEngine.LITELLM), VoiceSettingsUi.engines)
    }

    @Test
    fun `applying a preset sets voice and tone and selects it`() {
        val custom = VoiceSettings(engine = TtsEngine.LITELLM, voice = "cedar", instructions = "outro tom")
        assertEquals(-1, VoiceSettingsUi.presetIndex(custom))
        VoicePresets.ALL.forEachIndexed { index, preset ->
            val applied = VoiceSettingsUi.applyPreset(custom, preset)
            assertEquals(index, VoiceSettingsUi.presetIndex(applied))
            assertEquals(TtsEngine.LITELLM, applied.engine)
            assertEquals(custom.model, applied.model)
        }
    }

    @Test
    fun `voice index matches the list and alias names are unselected`() {
        assertEquals(VoicePresets.OPENAI_VOICES.indexOf("sage"), VoiceSettingsUi.voiceIndex(VoiceSettings(voice = " sage ")))
        assertEquals(-1, VoiceSettingsUi.voiceIndex(VoiceSettings(voice = "minha-voz")))
    }
}
