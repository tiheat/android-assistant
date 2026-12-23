package com.tiago.androidassistant.voice

import com.tiago.androidassistant.e2e.Smoke
import android.Manifest
import android.content.ComponentName
import android.content.Intent
import android.content.pm.PackageManager
import android.service.voice.VoiceInteractionService
import android.speech.RecognitionService
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.tiago.androidassistant.audio.log
import com.tiago.androidassistant.audio.targetContext
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.xmlpull.v1.XmlPullParser

/**
 * O que o sistema lê para listar o app em "Assistente digital": o serviço com a ação e a
 * permissão certas, e o `voice-interaction-service` com as classes que existem no APK.
 * Também registra se o app é o assistente padrão agora (não falha: depende do aparelho).
 * Só no Android 12+: até o 11 os componentes ficam desligados (ver
 * [VoiceAssistantEligibilityDeviceTest]).
 */
@Smoke
@RunWith(AndroidJUnit4::class)
class VoiceInteractionManifestDeviceTest {

    private val pm get() = targetContext.packageManager
    private val pkg get() = targetContext.packageName
    private val ns = "http://schemas.android.com/apk/res/android"

    @Before
    fun onlyWhenSupported() {
        assumeTrue("assistente digital só no Android 12+", AssistantRole.isSupported(targetContext))
    }

    @Test
    fun servicoDeVozDeclaradoComMetadataValido() {
        val services = pm.queryIntentServices(
            Intent(VoiceInteractionService.SERVICE_INTERFACE).setPackage(pkg),
            PackageManager.GET_META_DATA,
        )
        assertEquals(1, services.size)
        val info = services.single().serviceInfo
        assertEquals(Manifest.permission.BIND_VOICE_INTERACTION, info.permission)

        val parser = info.loadXmlMetaData(pm, VoiceInteractionService.SERVICE_META_DATA)
        assertNotNull("sem meta-data ${VoiceInteractionService.SERVICE_META_DATA}", parser)
        while (parser.next() != XmlPullParser.START_TAG) Unit
        assertEquals("voice-interaction-service", parser.name)
        val session = parser.getAttributeValue(ns, "sessionService")
        val recognition = parser.getAttributeValue(ns, "recognitionService")
        log("voice-interaction-service: session=$session recognition=$recognition " +
            "supportsAssist=${parser.getAttributeValue(ns, "supportsAssist")} " +
            "keyguard=${parser.getAttributeValue(ns, "supportsLaunchVoiceAssistFromKeyguard")}")
        // Classes referenciadas existem e o serviço de sessão é protegido.
        Class.forName(session)
        Class.forName(recognition)
        val sessionInfo = pm.getServiceInfo(ComponentName(pkg, session), 0)
        assertEquals(Manifest.permission.BIND_VOICE_INTERACTION, sessionInfo.permission)
        assertEquals("true", parser.getAttributeValue(ns, "supportsAssist"))
    }

    @Test
    fun reconhecedorDeclarado() {
        val services = pm.queryIntentServices(
            Intent(RecognitionService.SERVICE_INTERFACE).setPackage(pkg),
            PackageManager.GET_META_DATA,
        )
        assertEquals(1, services.size)
        assertNotNull(services.single().serviceInfo.metaData?.getInt(RecognitionService.SERVICE_META_DATA))
    }

    @Test
    fun registraSeEhOAssistentePadrao() {
        val isDefault = AssistantRole.isDefault(targetContext)
        log("assistente padrão: $isDefault; passos do seletor: ${AssistantRole.steps(targetContext)}")
        assertTrue(AssistantRole.steps(targetContext).isNotEmpty())
    }
}
