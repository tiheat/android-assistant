package com.tiago.androidassistant.e2e

import android.app.NotificationManager
import android.content.Intent
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.os.Build
import android.os.PowerManager
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.tiago.androidassistant.AppContainer
import com.tiago.androidassistant.MainActivity
import com.tiago.androidassistant.R
import com.tiago.androidassistant.audio.lowNoise
import com.tiago.androidassistant.audio.readWavAsset
import com.tiago.androidassistant.audio.targetContext
import com.tiago.androidassistant.core.AssistantController
import com.tiago.androidassistant.core.AssistantState
import com.tiago.androidassistant.core.KeyguardDeviceLock
import com.tiago.androidassistant.core.MessageRole
import com.tiago.androidassistant.core.MessageStatus
import com.tiago.androidassistant.service.AssistantService
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Ciclo de vida com o **serviço real** (`AssistantService`, foreground de microfone + notificação)
 * e o controlador do app com microfone/TTS fakes (hook debug-only): iniciar/parar, "Cancelar" da
 * notificação, restauração do modo sempre ouvindo (caminho do boot/atualização), tela apagada e
 * bloqueada, perda de foco de áudio e chamada. Morte do processo, `install -r` e reboot real não
 * cabem num teste no próprio processo: ficam em `.github/scripts/e2e-lifecycle.sh` (CI nightly) e
 * no roteiro do A32.
 */
@Full
@RunWith(AndroidJUnit4::class)
class E2eServiceLifecycleDeviceTest {

    @get:Rule
    val artifacts = FailureArtifactsRule()

    private var harness: E2eHarness? = null
    private var activity: ActivityScenario<MainActivity>? = null
    private val settings get() = AppContainer.get(targetContext).settingsRepository
    private var alwaysBefore: Boolean? = null

    /**
     * Valor do "sempre ouvindo" do usuário antes do teste, também em arquivo: se a instrumentação
     * morrer antes do @After (crash, timeout, cabo), o próximo teste/run restaura a partir dele.
     * O `run-instrumented.sh` ainda restaura o valor de antes do run num `trap` de saída.
     */
    private val alwaysBackup get() = java.io.File(targetContext.filesDir, "e2e-always-listening.backup")

    @Before
    fun setUp() {
        grantRuntimePermissions()
        wakeAndUnlock()
        val stale = alwaysBackup.takeIf { it.isFile }?.readText()?.trim()?.toBooleanStrictOrNull()
        alwaysBefore = stale ?: runBlocking { settings.isAlwaysListening() }
        if (stale != null) {
            e2eLog("restaurando sempre ouvindo=$stale de um run anterior interrompido")
            runBlocking { settings.setAlwaysListening(stale) }
        }
        alwaysBackup.writeText(alwaysBefore.toString())
    }

    @After
    fun tearDown() {
        try {
            AssistantService.stop(targetContext)
            waitFor(10_000, "serviço parado") { !serviceRunning() }
        } catch (_: Throwable) {
        }
        activity?.close()
        harness?.close()
        alwaysBefore?.let { runBlocking { settings.setAlwaysListening(it) } }
        alwaysBackup.delete()
        wakeAndUnlock()
    }

    private fun harness(build: () -> E2eHarness = { E2eHarness() }): E2eHarness = build().also { harness = it }

    /** FGS de microfone só sobe com o app visível (Android 14+): abre a tela principal antes. */
    private fun openApp() {
        activity = ActivityScenario.launch(MainActivity::class.java)
        Thread.sleep(500)
    }

    private fun serviceRunning(): Boolean =
        shell("dumpsys activity services ${targetContext.packageName}").contains("AssistantService")

    private fun serviceNotificationText(): String? {
        val nm = targetContext.getSystemService(NotificationManager::class.java)
        return nm.activeNotifications.firstOrNull { it.id == 1001 }
            ?.notification?.extras?.getCharSequence(android.app.Notification.EXTRA_TEXT)?.toString()
    }

    private fun startService(h: E2eHarness) {
        openApp()
        assertEquals(null, AssistantService.start(targetContext))
        h.awaitState(180_000) { it == AssistantState.Listening }
        waitFor(10_000, "serviço em execução") { serviceRunning() }
    }

    private fun sendServiceAction(action: String) {
        targetContext.startService(Intent(targetContext, AssistantService::class.java).setAction(action))
    }

    private val oiLume get() = readWavAsset("wake/oi_lume_dora.wav")

    /** S-01: iniciar pelo serviço mostra a notificação "ouvindo"; parar tira a notificação e solta tudo. */
    @Smoke
    @Test
    fun s01_servicoIniciaComNotificacaoEPara() {
        val h = harness()
        startService(h)
        if (Build.VERSION.SDK_INT < 33 || android.content.pm.PackageManager.PERMISSION_GRANTED ==
            targetContext.checkSelfPermission(android.Manifest.permission.POST_NOTIFICATIONS)
        ) {
            waitFor(10_000, "notificação 'ouvindo'") {
                serviceNotificationText() == targetContext.getString(R.string.assistant_service_listening)
            }
        }
        assertTrue("microfone aberto escutando", h.mic.isOpen)
        sendServiceAction(AssistantService.ACTION_STOP)
        h.awaitState(15_000) { it == AssistantState.Stopped }
        waitFor(10_000, "serviço encerrado") { !serviceRunning() }
        waitFor(5_000, "notificação removida") { serviceNotificationText() == null }
        assertFalse("microfone solto", h.mic.isOpen)
        assertFalse("Parar desliga o sempre ouvindo", runBlocking { settings.isAlwaysListening() })
    }

    /** S-02: "Parar" da notificação durante a fala corta o TTS e volta a escutar (ADR 0031). */
    @Test
    fun s02_cancelarDaNotificacaoDuranteAFala() {
        val h = harness { E2eHarness(tts = RecordingSynthesizer(utteranceMs = 8_000)) }
        h.llm.enqueueSse("Uma resposta comprida para dar tempo de cancelar.")
        startService(h)
        h.mic.enqueue(lowNoise(0.5f), oiLume, lowNoise(0.4f, seed = 5), readWavAsset("stt/frase1.wav"), lowNoise(2f, seed = 6))
        h.awaitState(90_000) { it.isSpeakingPhase }
        val stops = h.tts.stopCount
        sendServiceAction(AssistantService.ACTION_CANCEL_TURN)
        h.awaitState(10_000) { it == AssistantState.Listening }
        assertTrue(h.tts.stopCount > stops)
        // O texto já tinha chegado inteiro: a troca fica (DONE) para o contexto.
        assertEquals(MessageStatus.DONE, h.controller.messages.value.last().status)
    }

    /** S-03: restauração com "sempre ouvindo" ligado (o que o boot/atualização chamam) volta a escutar. */
    @Smoke
    @Test
    fun s03_restauracaoSempreOuvindoVoltaAEscutar() {
        val h = harness()
        runBlocking { settings.setAlwaysListening(true) }
        openApp()
        assertEquals(null, AssistantService.restore(targetContext))
        h.awaitState(180_000) { it == AssistantState.Listening }
        waitFor(10_000, "serviço em execução") { serviceRunning() }
        // Parar pela notificação desliga o modo (senão voltaria no próximo boot).
        sendServiceAction(AssistantService.ACTION_STOP)
        waitFor(10_000, "serviço encerrado") { !serviceRunning() }
        assertFalse(runBlocking { settings.isAlwaysListening() })
    }

    /** S-04: restauração sem "sempre ouvindo" não abre microfone e o serviço sai. */
    @Test
    fun s04_restauracaoSemSempreOuvindoNaoSobe() {
        val h = harness()
        runBlocking { settings.setAlwaysListening(false) }
        openApp()
        assertEquals(null, AssistantService.restore(targetContext))
        Thread.sleep(3_000)
        waitFor(10_000, "serviço encerrado") { !serviceRunning() }
        assertEquals(AssistantState.Stopped, h.controller.state.value)
        assertEquals(0, h.mic.opens)
    }

    /**
     * S-05: tela apagada com a escuta ligada: a wake word continua funcionando (FGS + wake lock) e,
     * com o aparelho bloqueado, a conversa anterior **não** vai ao LLM (privacidade). Usa o
     * `KeyguardDeviceLock` real.
     */
    @Test
    fun s05_telaApagadaSegueEscutandoSemVazarContexto() {
        // Emulador com a tela de bloqueio desligada ("Nenhum"): liga o keyguard de deslizar para o
        // cenário existir (sem keyguard, tela acesa = desbloqueado, por desenho). Restaura no fim.
        val lockDisabled = isEmulator && shell("locksettings get-disabled").trim() == "true"
        if (lockDisabled) shell("locksettings set-disabled false")
        try {
            s05Body()
        } finally {
            if (lockDisabled) shell("locksettings set-disabled true")
        }
    }

    private fun s05Body() {
        val h = harness { E2eHarness(deviceLock = null) }
        h.llm.enqueueSse("Resposta desbloqueada.")
        h.llm.enqueueSse("Resposta bloqueada.")
        startService(h)
        h.controller.submitText("conversa de antes")
        runBlocking {
            withTimeout(60_000) { h.controller.messages.first { m -> m.any { it.role == MessageRole.ASSISTANT && it.status == MessageStatus.DONE } } }
        }
        h.awaitState(30_000) { it == AssistantState.Listening }
        h.llm.takeRequestJson()

        shell("input keyevent KEYCODE_SLEEP")
        val power = targetContext.getSystemService(PowerManager::class.java)
        waitFor(10_000, "tela apagada") { !power.isInteractive }
        assertTrue("bloqueio não detectado com a tela apagada", KeyguardDeviceLock(targetContext).isLocked())
        val keyguard = targetContext.getSystemService(android.app.KeyguardManager::class.java)
        runCatching { waitFor(5_000, "keyguard ativo") { keyguard.isKeyguardLocked } }
        assumeTrue("aparelho sem tela de bloqueio (keyguard) após apagar a tela", keyguard.isKeyguardLocked)
        Thread.sleep(1_000)
        assertEquals("escuta segue com a tela apagada", AssistantState.Listening, h.controller.state.value)

        h.mic.enqueue(lowNoise(0.5f), oiLume, lowNoise(0.4f, seed = 5), readWavAsset("stt/frase2.wav"), lowNoise(2f, seed = 6))
        waitFor(120_000, "2º pedido ao LLM") { h.llm.requestCount >= 2 }
        val locked = h.llm.takeRequestJson()!!.getJSONArray("messages")
        val roles = (0 until locked.length()).map { locked.getJSONObject(it).getString("role") }
        e2eLog("S-05: papéis do pedido bloqueado = $roles")
        assertEquals("pedido bloqueado só com system + o comando", listOf("system", "user"), roles)
        h.awaitState(60_000) { it == AssistantState.Listening }
    }

    /** S-06: outro app toma o foco de áudio durante a fala: a fala para e a escuta volta. */
    @Test
    fun s06_perdaDeFocoDuranteAFala() {
        val h = harness { E2eHarness(tts = RecordingSynthesizer(utteranceMs = 8_000)) }
        h.llm.enqueueSse("Resposta longa que vai ser interrompida.")
        startService(h)
        // Pedido falado: texto digitado não fala nem pede foco (ADR 0031).
        h.mic.enqueue(lowNoise(0.5f), oiLume, lowNoise(0.4f, seed = 5), readWavAsset("stt/frase1.wav"), lowNoise(2f, seed = 6))
        h.awaitState(90_000) { it.isSpeakingPhase }
        val audio = targetContext.getSystemService(AudioManager::class.java)
        val other = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN)
            .setAudioAttributes(AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA).build())
            .setOnAudioFocusChangeListener { }
            .build()
        val stops = h.tts.stopCount
        try {
            assertEquals(AudioManager.AUDIOFOCUS_REQUEST_GRANTED, audio.requestAudioFocus(other))
            h.awaitState(10_000) { it == AssistantState.Listening }
            assertTrue("TTS não parou ao perder o foco", h.tts.stopCount > stops)
        } finally {
            audio.abandonAudioFocusRequest(other)
        }
    }

    /**
     * S-07: ligação em curso (só emulador: liga para um número fake do modem simulado): o foco é
     * recusado, a resposta fica só na tela, sem fala nem bipe.
     */
    @Test
    fun s07_chamadaEmCursoRespostaSoNaTela() {
        assumeTrue("só no emulador (faria uma ligação de verdade no aparelho)", isEmulator)
        val h = harness()
        h.llm.enqueueSse("Resposta durante a ligação.")
        startService(h)
        val audio = targetContext.getSystemService(AudioManager::class.java)
        try {
            shell("am start -a android.intent.action.CALL -d tel:5551234")
            val inCall = runCatching {
                waitFor(15_000, "ligação ativa") { audio.mode == AudioManager.MODE_IN_CALL || audio.mode == AudioManager.MODE_IN_COMMUNICATION }
            }.isSuccess
            assumeTrue("a imagem do emulador não iniciou a ligação (sem discador/modem)", inCall)
            h.controller.dismissNotice()
            // Pedido falado (o microfone do teste é fake): texto digitado nem pede o foco (ADR 0031).
            h.mic.enqueue(lowNoise(0.5f), oiLume, lowNoise(0.4f, seed = 5), readWavAsset("stt/frase1.wav"), lowNoise(2f, seed = 6))
            assertEquals(AssistantController.NOTICE_FOCUS_DENIED, h.awaitNotice(60_000) { it == AssistantController.NOTICE_FOCUS_DENIED })
            assertTrue("falou durante a ligação: ${h.tts.spoken}", h.tts.spoken.isEmpty())
            assertEquals("Resposta durante a ligação.", h.controller.messages.value.last().text)
        } finally {
            shell("input keyevent KEYCODE_ENDCALL")
            Thread.sleep(1_000)
            wakeAndUnlock()
        }
    }

    /** S-09: liga/desliga a escuta várias vezes seguidas (laço/religar): sempre volta, sem microfone preso nem erro. */
    @Test
    fun s09_ligarEDesligarRepetidasVezes() {
        val h = harness()
        openApp()
        val rounds = 5
        repeat(rounds) { i ->
            assertEquals(null, AssistantService.start(targetContext))
            h.awaitState(60_000) { it == AssistantState.Listening }
            assertTrue("microfone fechado na volta #$i", h.mic.isOpen)
            AssistantService.stop(targetContext)
            h.awaitState(15_000) { it == AssistantState.Stopped }
            waitFor(10_000, "serviço parado na volta #$i") { !serviceRunning() }
            assertFalse("microfone preso na volta #$i", h.mic.isOpen)
        }
        assertEquals(rounds, h.mic.opens)
        assertFalse("sem erro no laço", h.states.any { it is AssistantState.Error })
        E2eMetrics.record("pss_after_toggle_loop_kb", E2eMetrics.pssKb(), "KB", "S-09")
    }

    /** S-08: o microfone falha no meio da escuta (ex.: outro app/ligação tomou a captura): Error, sem crash. */
    @Test
    fun s08_falhaDoMicrofoneViraErroSemCrash() {
        val h = harness()
        startService(h)
        h.mic.fail("captura interrompida pelo sistema")
        val error = h.awaitState(15_000) { it is AssistantState.Error } as AssistantState.Error
        assertTrue(error.message.contains("Microfone"))
        // O estado vira Error antes do finally da sessão fechar o microfone: espera curta.
        waitFor(5_000, "microfone solto depois do erro") { !h.mic.isOpen }
        // "Tentar de novo" como a UI faz (pelo serviço) logo depois da falha: o fim da sessão
        // anterior não pode encerrar o serviço e derrubar a sessão nova (corrida vista no API 35).
        assertEquals(null, AssistantService.start(targetContext))
        h.awaitState(60_000) { it == AssistantState.Listening }
        waitFor(10_000, "serviço em execução depois de tentar de novo") { serviceRunning() }
        // A sessão nova segue de pé depois que o fim da anterior foi processado.
        Thread.sleep(2_000)
        assertEquals(AssistantState.Listening, h.controller.state.value)
        assertTrue("serviço caiu depois de tentar de novo", serviceRunning())
    }
}
