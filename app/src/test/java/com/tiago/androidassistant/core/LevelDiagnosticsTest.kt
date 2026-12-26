package com.tiago.androidassistant.core

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class LevelDiagnosticsTest {

    @get:Rule
    val tmp = TemporaryFolder()

    @Test
    fun `relata nivel, silencio digital e atraso por janela`() {
        val logs = mutableListOf<String>()
        val d = LevelDiagnostics(log = { logs += it }, reportSamples = 3_200)
        d.onListeningAudio(FloatArray(1_600) { 0.1f }, lagSamples = 0)
        d.onListeningAudio(FloatArray(1_600), lagSamples = 3_200) // bloco zerado
        assertEquals(1, logs.size)
        val line = logs.single()
        assertTrue(line, line.contains("pico=-20.0 dBFS"))
        assertTrue(line, line.contains("rms=-23.0 dBFS")) // metade do tempo a -20 dB
        assertTrue(line, line.contains("silencioDigital=50%"))
        assertTrue(line, line.contains("atrasoMax=200 ms"))
    }

    @Test
    fun `anel guarda os ultimos segundos em ordem e entrega no prazo`() {
        val dumps = mutableListOf<FloatArray>()
        val d = LevelDiagnostics(log = {}, dump = { dumps += it }, reportSamples = 1_000_000, dumpSamples = 4, ringSamples = 3)
        d.onListeningAudio(floatArrayOf(1f, 2f), 0)
        d.onListeningAudio(floatArrayOf(3f, 4f), 0)
        assertEquals(1, dumps.size)
        assertArrayEquals(floatArrayOf(2f, 3f, 4f), dumps.single(), 0f)
    }

    @Test
    fun `grava WAV PCM16 que o leitor dos testes entende`() {
        val f = File(tmp.root, "diag/x.wav")
        writeWav16(f, floatArrayOf(0f, 0.5f, -1f))
        val b = f.readBytes()
        assertEquals("RIFF", String(b, 0, 4))
        assertEquals(44 + 6, b.size)
    }

    @Test
    fun `loga picos de score acima do quase-acerto e o maximo da janela`() {
        val logs = mutableListOf<String>()
        val d = LevelDiagnostics(log = { logs += it }, reportSamples = 3_200, nearMiss = 0.1f)
        d.onListeningAudio(FloatArray(1_600), 0)
        listOf(0.01f, 0.2f, 0.7f, 0.3f, 0.05f, 0.02f).forEach(d::onWakeScore)
        assertEquals(listOf("KWS diag: score=0.700 (90 ms acima de 0.100) t=0.1 s"), logs)
        d.onListeningAudio(FloatArray(1_600), 0)
        assertTrue(logs.last(), logs.last().endsWith("scoreMax=0.700"))
        d.onListeningAudio(FloatArray(3_200), 0)
        assertTrue("sem score na janela, sem campo", !logs.last().contains("scoreMax"))
    }

    @Test
    fun `wake conf aceita limiar e coleta e ignora lixo`() {
        assertEquals(WakeDiagConfig(), WakeDiagConfig.parse(""))
        assertEquals(
            WakeDiagConfig(threshold = 0.35f, collect = true, maxCollectFiles = 20),
            WakeDiagConfig.parse("# calibração\nthreshold = 0.35\ncollect=1\nmax_files=20\n"),
        )
        assertEquals(WakeDiagConfig(threshold = null), WakeDiagConfig.parse("threshold=2.5\ncollect=0"))
        assertEquals(WakeDiagConfig(threshold = 1.5f), WakeDiagConfig.parse("threshold=1.5")) // > 1 desliga o disparo (coleta)
    }
}
