package com.tiago.androidassistant.voice

import org.junit.Assert.assertEquals
import org.junit.Test

class AssistantRoleTest {

    @Test
    fun `api 29+ com papel disponivel tenta o RoleManager e depois os ajustes`() {
        assertEquals(
            listOf(RolePickerStep.REQUEST_ROLE, RolePickerStep.VOICE_INPUT_SETTINGS, RolePickerStep.DEFAULT_APPS_SETTINGS),
            AssistantRole.pickerSteps(sdkInt = 33, roleAvailable = true),
        )
    }

    @Test
    fun `papel indisponivel vai direto para os ajustes`() {
        assertEquals(
            listOf(RolePickerStep.VOICE_INPUT_SETTINGS, RolePickerStep.DEFAULT_APPS_SETTINGS),
            AssistantRole.pickerSteps(sdkInt = 33, roleAvailable = false),
        )
    }

    @Test
    fun `antes do RoleManager (api 26-28) usa os ajustes de entrada de voz`() {
        assertEquals(
            listOf(RolePickerStep.VOICE_INPUT_SETTINGS, RolePickerStep.DEFAULT_APPS_SETTINGS),
            AssistantRole.pickerSteps(sdkInt = 26, roleAvailable = true),
        )
    }

    @Test
    fun `assistente digital so a partir do Android 12 (api 31)`() {
        for (sdk in 26..30) assertEquals("api $sdk", false, AssistantRole.isSupported(sdk))
        for (sdk in 31..36) assertEquals("api $sdk", true, AssistantRole.isSupported(sdk))
    }
}
