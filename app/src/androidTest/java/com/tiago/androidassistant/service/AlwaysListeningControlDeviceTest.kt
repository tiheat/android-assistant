package com.tiago.androidassistant.service

import com.tiago.androidassistant.e2e.DeviceOnly
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.tiago.androidassistant.AppContainer
import com.tiago.androidassistant.audio.log
import com.tiago.androidassistant.audio.targetContext
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Controle manual do modo "sempre ouvindo" no device sem UI (ex.: aparelho com PIN). Só roda
 * com argumento, então não mexe no aparelho na suíte normal:
 *
 * ```
 * adb shell am instrument -w -e class com.tiago.androidassistant.service.AlwaysListeningControlDeviceTest \
 *   -e alwaysListening true|false [-e checkLlm true] com.tiago.androidassistant.test/androidx.test.runner.AndroidJUnitRunner
 * ```
 * Ligar só grava a preferência (a restauração vem por `install -r` → MY_PACKAGE_REPLACED,
 * boot ou reinício sticky); desligar também para o serviço.
 */
@DeviceOnly
@RunWith(AndroidJUnit4::class)
class AlwaysListeningControlDeviceTest {

    private val args get() = InstrumentationRegistry.getArguments()

    @Test
    fun aplicarModoSempreOuvindo() = runBlocking {
        val value = args.getString("alwaysListening")
        assumeTrue("só com -e alwaysListening true|false", value != null)
        val enabled = value.toBoolean()
        val repo = AppContainer.get(targetContext).settingsRepository
        repo.setAlwaysListening(enabled)
        if (!enabled) AssistantService.stop(targetContext)
        assertEquals(enabled, repo.isAlwaysListening())
        log("sempre ouvindo = $enabled")
    }

    /**
     * Informa o valor atual (`-e readAlwaysListening true`) como status da instrumentação
     * (`am instrument -r` → `INSTRUMENTATION_STATUS: alwaysListening=…`): o
     * `.github/scripts/e2e-lifecycle.sh` guarda e restaura o modo do usuário no fim.
     */
    @Test
    fun informarModoSempreOuvindo() = runBlocking {
        assumeTrue("só com -e readAlwaysListening true", args.getString("readAlwaysListening") == "true")
        val value = AppContainer.get(targetContext).settingsRepository.isAlwaysListening()
        InstrumentationRegistry.getInstrumentation().sendStatus(0, android.os.Bundle().apply { putString("alwaysListening", value.toString()) })
        log("sempre ouvindo atual = $value")
    }

    /** Configurações do LLM do usuário continuam lá (sem imprimir valores). */
    @Test
    fun configuracoesDoLlmPreservadas() = runBlocking {
        assumeTrue("só com -e checkLlm true", args.getString("checkLlm") == "true")
        val s = AppContainer.get(targetContext).settingsRepository.read()
        log("LLM: baseUrl=${s.baseUrl.isNotBlank()} model=${s.model.isNotBlank()} apiKey=${s.hasApiKey} systemPrompt=${s.systemPrompt.isNotBlank()}")
        assertTrue(s.isConfigured)
    }
}
