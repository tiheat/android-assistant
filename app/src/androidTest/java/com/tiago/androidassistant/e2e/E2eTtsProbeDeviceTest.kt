package com.tiago.androidassistant.e2e

import android.speech.tts.TextToSpeech
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.tiago.androidassistant.audio.targetContext
import com.tiago.androidassistant.audio.tts.AndroidTtsSynthesizer
import com.tiago.androidassistant.audio.tts.TtsEvent
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.util.Locale
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/**
 * T-01/T-02: sondagem do TTS do sistema na imagem atual. O smoke usa TTS fake; aqui fica
 * registrado se a imagem tem motor e voz pt-BR (as imagens `google_apis` do emulador variam; não
 * há doc oficial por API). A sondagem nunca falha por falta de pt-BR — só registra
 * (`adb logcat -s E2E | grep TTS_PROBE`); a fala real roda quando há pt-BR. Falha, sim, quando a
 * imagem tem motor instalado e o app não o enxerga (visibilidade de pacotes, Android 11+).
 */
@Full
@RunWith(AndroidJUnit4::class)
class E2eTtsProbeDeviceTest {

    @get:Rule
    val artifacts = FailureArtifactsRule()

    private data class Probe(val initOk: Boolean, val engine: String?, val ptBr: Int?)

    private fun probe(): Probe {
        val latch = CountDownLatch(1)
        var status = TextToSpeech.ERROR
        var tts: TextToSpeech? = null
        InstrumentationRegistry.getInstrumentation().runOnMainSync {
            tts = TextToSpeech(targetContext) { s ->
                status = s
                latch.countDown()
            }
        }
        val inited = latch.await(20, TimeUnit.SECONDS) && status == TextToSpeech.SUCCESS
        return try {
            Probe(inited, tts?.defaultEngine, if (inited) tts?.isLanguageAvailable(Locale("pt", "BR")) else null)
        } finally {
            tts?.shutdown()
        }
    }

    @Test
    fun t01_sondaMotorEVozPtBr() {
        val p = probe()
        val ptBr = when (p.ptBr) {
            null -> "n/a"
            TextToSpeech.LANG_COUNTRY_AVAILABLE, TextToSpeech.LANG_COUNTRY_VAR_AVAILABLE -> "disponível"
            TextToSpeech.LANG_AVAILABLE -> "só pt (sem BR)"
            TextToSpeech.LANG_MISSING_DATA -> "falta baixar dados"
            else -> "indisponível (${p.ptBr})"
        }
        val installed = installedTtsServices()
        val visible = visibleTtsServices()
        e2eLog(
            "TTS_PROBE api=${android.os.Build.VERSION.SDK_INT} init=${p.initOk} engine=${p.engine} ptBR=$ptBr " +
                "motores(sistema)=$installed motores(app)=$visible",
        )
        // Imagem com motor que o app não enxerga = falta o <queries> TTS_SERVICE no manifest
        // (Android 11+); sem isto o t02 só pularia e a falta de voz passaria despercebida.
        assertTrue(
            "o sistema tem motor TTS $installed mas o app não enxerga nenhum (visibilidade de pacotes)",
            installed.isEmpty() || visible.isNotEmpty(),
        )
    }

    private fun visibleTtsServices(): List<String> =
        targetContext.packageManager
            .queryIntentServices(android.content.Intent(TextToSpeech.Engine.INTENT_ACTION_TTS_SERVICE), 0)
            .map { it.serviceInfo.packageName }
            .distinct()

    /** Pelo shell, que enxerga todos os pacotes: o que a imagem tem instalado. */
    private fun installedTtsServices(): List<String> =
        InstrumentationRegistry.getInstrumentation().uiAutomation
            .executeShellCommand("pm query-services --brief -a ${TextToSpeech.Engine.INTENT_ACTION_TTS_SERVICE}")
            .use { pfd -> android.os.ParcelFileDescriptor.AutoCloseInputStream(pfd).bufferedReader().readLines() }
            .map { it.trim() }
            .filter { '/' in it && ' ' !in it }
            .map { it.substringBefore('/') }
            .distinct()

    /**
     * No aparelho físico, fala de verdade pelo `AndroidTtsSynthesizer` (até `Completed`). No
     * emulador do CI (`-no-audio`, sem saída de áudio) sintetiza para arquivo: confere que o motor
     * e a voz pt-BR geram áudio; se nem isso a imagem fizer, registra e pula.
     */
    @Test
    fun t02_falaRealEmPtBrQuandoDisponivel() {
        val p = probe()
        assumeTrue(
            "imagem sem motor TTS ou sem pt-BR (ver TTS_PROBE)",
            p.initOk && (p.ptBr == TextToSpeech.LANG_COUNTRY_AVAILABLE || p.ptBr == TextToSpeech.LANG_COUNTRY_VAR_AVAILABLE),
        )
        if (isEmulator) synthesizeToFileOrSkip() else speakOnDevice()
    }

    private fun speakOnDevice() {
        val tts = AndroidTtsSynthesizer(targetContext)
        try {
            runBlocking {
                withTimeout(20_000) { tts.isReady.first { it } }
                val done = async(Dispatchers.Default, start = CoroutineStart.UNDISPATCHED) {
                    withTimeout(30_000) { tts.events.first { it is TtsEvent.Completed || it is TtsEvent.Error } }
                }
                tts.speak("Teste de voz do assistente.")
                val event = done.await()
                assertTrue("TTS falhou: $event", event is TtsEvent.Completed)
            }
        } finally {
            tts.release()
        }
    }

    private fun synthesizeToFileOrSkip() {
        val inited = CountDownLatch(1)
        val finished = CountDownLatch(1)
        var error: Int? = null
        var tts: TextToSpeech? = null
        InstrumentationRegistry.getInstrumentation().runOnMainSync {
            tts = TextToSpeech(targetContext) { inited.countDown() }
        }
        val out = java.io.File(targetContext.cacheDir, "tts-probe.wav").apply { delete() }
        try {
            assertTrue("TTS não iniciou", inited.await(20, TimeUnit.SECONDS))
            val engine = tts!!
            engine.setLanguage(Locale("pt", "BR"))
            engine.setOnUtteranceProgressListener(object : android.speech.tts.UtteranceProgressListener() {
                override fun onStart(utteranceId: String?) = Unit
                override fun onDone(utteranceId: String?) = finished.countDown()

                @Deprecated("API antiga")
                override fun onError(utteranceId: String?) {
                    error = TextToSpeech.ERROR
                    finished.countDown()
                }

                override fun onError(utteranceId: String?, errorCode: Int) {
                    error = errorCode
                    finished.countDown()
                }
            })
            engine.synthesizeToFile("Teste de voz do assistente.", android.os.Bundle(), out, "probe")
            assertTrue("síntese não terminou", finished.await(30, TimeUnit.SECONDS))
            e2eLog("TTS_PROBE síntese em arquivo: erro=$error bytes=${out.length()}")
            assumeTrue("motor do emulador não sintetiza (erro $error); fala real só no aparelho", error == null)
            assertTrue("áudio vazio (${out.length()} bytes)", out.length() > 1_000)
        } finally {
            tts?.shutdown()
            out.delete()
        }
    }
}
