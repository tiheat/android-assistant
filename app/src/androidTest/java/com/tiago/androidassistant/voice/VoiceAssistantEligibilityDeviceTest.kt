package com.tiago.androidassistant.voice

import com.tiago.androidassistant.e2e.Full
import android.content.ComponentName
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.provider.Settings
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.tiago.androidassistant.audio.log
import com.tiago.androidassistant.audio.targetContext
import com.tiago.androidassistant.service.AssistantService
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/**
 * P2-1 no aparelho: até o Android 11 o app não se oferece como assistente digital (o stub de
 * RecognitionService viraria o reconhecedor padrão); no 12+ continua elegível. Roda em qualquer
 * API (sem argumento extra); o resultado esperado depende do `Build.VERSION.SDK_INT`.
 */
@Full
@RunWith(AndroidJUnit4::class)
class VoiceAssistantEligibilityDeviceTest {

    private val pm get() = targetContext.packageManager
    private val expected = Build.VERSION.SDK_INT >= Build.VERSION_CODES.S

    private fun enabled(cls: Class<*>): Boolean =
        pm.getServiceInfo(ComponentName(targetContext, cls), PackageManager.MATCH_DISABLED_COMPONENTS).enabled

    @Test
    fun componentesDeAssistenteSeguemAVersao() {
        assertEquals(expected, AssistantRole.isSupported(targetContext))
        assertEquals(expected, enabled(AssistantInteractionService::class.java))
        assertEquals(expected, enabled(AssistantSessionService::class.java))
        assertEquals(expected, enabled(AssistantRecognitionService::class.java))
        assertTrue("a escuta (FGS) continua em todas as versões", enabled(AssistantService::class.java))
        log("api ${Build.VERSION.SDK_INT}: assistente digital ${if (expected) "elegível" else "desligado"}")
    }

    @Test
    fun ate11NaoApareceComoAssistenteNemReconhecedor() {
        val pkg = targetContext.packageName
        fun offered(action: String) = pm.queryIntentServices(Intent(action), 0).any { it.serviceInfo.packageName == pkg }
        assertEquals(expected, offered("android.service.voice.VoiceInteractionService"))
        assertEquals(expected, offered("android.speech.RecognitionService"))
        if (!expected) {
            val recognizer = Settings.Secure.getString(targetContext.contentResolver, "voice_recognition_service").orEmpty()
            assertNotEquals("o stub não pode ser o reconhecedor padrão", ComponentName(targetContext, AssistantRecognitionService::class.java).flattenToString(), recognizer)
            assertEquals(false, VoiceServiceBinding.isAssistant(targetContext))
        }
    }

    /** Migração de versões antigas: estado ENABLED explícito (religamento antigo) volta ao manifest. */
    @Test
    fun ate11LimpaEstadoExplicitoGravadoPorVersaoAntiga() {
        org.junit.Assume.assumeTrue("só até o Android 11", !expected)
        val component = ComponentName(targetContext, AssistantInteractionService::class.java)
        pm.setComponentEnabledSetting(component, PackageManager.COMPONENT_ENABLED_STATE_ENABLED, PackageManager.DONT_KILL_APP)
        assertEquals(true, enabledNow(AssistantInteractionService::class.java))
        val reset = LegacyAssistantCleanup.apply(supported = false, states = LegacyAssistantCleanup.packageStates(targetContext))
        assertEquals(listOf(AssistantInteractionService::class.java.name), reset)
        assertEquals(PackageManager.COMPONENT_ENABLED_STATE_DEFAULT, pm.getComponentEnabledSetting(component))
        assertEquals(false, enabledNow(AssistantInteractionService::class.java))
    }

    private fun enabledNow(cls: Class<*>): Boolean =
        pm.queryIntentServices(Intent("android.service.voice.VoiceInteractionService"), 0)
            .any { it.serviceInfo.name == cls.name && it.serviceInfo.packageName == targetContext.packageName }
}
