package com.tiago.androidassistant.audio

import com.tiago.androidassistant.e2e.Full
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.tiago.androidassistant.AppContainer
import com.tiago.androidassistant.audio.tts.RemoteTtsConfig
import com.tiago.androidassistant.audio.tts.RemoteTtsException
import com.tiago.androidassistant.audio.tts.RemoteTtsSynthesizer
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import org.junit.runner.RunWith

/** Ligação real no AppContainer: o assistente fala pelo RemoteTtsSynthesizer e a amostra mapeia erros. */
@Full
@RunWith(AndroidJUnit4::class)
class RemoteTtsWiringDeviceTest {
    private val container get() = AppContainer.get(InstrumentationRegistry.getInstrumentation().targetContext)

    @Test
    fun assistantSpeaksThroughRemoteSynthesizerWithFallback() {
        assertTrue(container.speechSynthesizer is RemoteTtsSynthesizer)
        container.onVoiceSettingsChanged()
    }

    @Test
    fun previewOnUnreachableServerFailsWithNetworkError() = runBlocking {
        // Porta 9 (discard) no loopback: conexão recusada na hora, sem tráfego externo.
        val config = RemoteTtsConfig(baseUrl = "http://127.0.0.1:9", model = "m", voice = "marin")
        try {
            container.previewVoice(config, "Oi")
            fail("esperava erro de rede")
        } catch (e: RemoteTtsException.Network) {
            // ok
        } finally {
            container.stopVoicePreview()
        }
    }
}
