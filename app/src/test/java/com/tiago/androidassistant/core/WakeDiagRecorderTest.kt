package com.tiago.androidassistant.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class WakeDiagRecorderTest {

    @get:Rule
    val tmp = TemporaryFolder()

    @Test
    fun `por padrao nao cria diretorio nem grava wav`() {
        val dir = File(tmp.root, "diag")
        val recorder = WakeDiagRecorder(dir, nowMs = { 1_000L })
        assertFalse(WakeDiagConfig().audioDumpEnabled)
        assertFalse(recorder.record(floatArrayOf(0.1f, -0.1f, 0.5f), WakeDiagConfig()))
        assertFalse(dir.exists())
        assertEquals(emptyList<File>(), dir.listFiles()?.toList() ?: emptyList<File>())
    }

    @Test
    fun `desligado apaga kws_last legado e tmp mas preserva collect existente`() {
        val dir = File(tmp.root, "diag")
        val collect = File(dir, "collect").apply { mkdirs() }
        val legacy = File(dir, WakeDiagRecorder.LAST_FILE).apply { writeText("audio ambiente antigo") }
        val legacyTmp = File(dir, "${WakeDiagRecorder.LAST_FILE}.tmp").apply { writeText("parcial") }
        val kept = File(collect, "kws_1.wav").apply { writeText("opt-in anterior") }
        val recorder = WakeDiagRecorder(dir, nowMs = { 1_000L })
        assertFalse(recorder.record(floatArrayOf(0.1f), WakeDiagConfig()))
        assertFalse(legacy.exists())
        assertFalse(legacyTmp.exists())
        assertEquals("opt-in anterior", kept.readText())
        // Idempotente: rodar de novo sem opt-in não falha nem mexe em collect/.
        assertFalse(recorder.record(floatArrayOf(0.2f), WakeDiagConfig()))
        assertEquals(listOf("collect"), dir.listFiles()!!.map { it.name })
        assertEquals("opt-in anterior", kept.readText())
    }

    @Test
    fun `threshold sozinho nao liga o dump de audio`() {
        val dir = File(tmp.root, "diag")
        val config = WakeDiagConfig.parse("threshold=0.4\n")
        assertFalse(config.audioDumpEnabled)
        assertFalse(WakeDiagRecorder(dir).record(floatArrayOf(0.2f), config))
        assertFalse(dir.exists())
    }

    @Test
    fun `dump igual a 1 grava so kws_last sobrescrevendo o mesmo arquivo`() {
        val dir = File(tmp.root, "diag")
        val recorder = WakeDiagRecorder(dir, nowMs = { 1_000L })
        val config = WakeDiagConfig.parse("dump=1\n")
        assertTrue(config.audioDumpEnabled)
        assertTrue(recorder.record(floatArrayOf(0f, 0.5f, -1f), config))
        val last = File(dir, "kws_last.wav")
        assertTrue(last.isFile)
        assertFalse(File(dir, "collect").exists())
        val first = last.readBytes()
        assertTrue(recorder.record(floatArrayOf(-0.5f, 0.25f, 0f), config))
        assertEquals(listOf("kws_last.wav"), dir.listFiles()!!.map { it.name })
        val b = last.readBytes()
        assertEquals(first.size, b.size)
        // Segunda janela substituiu a primeira (PCM16: -0.5 -> -16383/16384).
        assertTrue(b[44] != first[44] || b[45] != first[45])
        assertFalse(File(dir, "kws_last.wav.tmp").exists())
    }

    @Test
    fun `collect igual a 1 grava kws_last e janelas respeitando max_files`() {
        val dir = File(tmp.root, "diag")
        var now = 1_700_000_000_000L
        val recorder = WakeDiagRecorder(dir, nowMs = { now })
        val config = WakeDiagConfig.parse("collect=1\nmax_files=3\n")
        repeat(5) { i ->
            now += 30_000L
            assertTrue(recorder.record(floatArrayOf(i.toFloat() / 10f, 0f, 0f), config))
        }
        assertTrue(File(dir, "kws_last.wav").isFile)
        val collected = File(dir, "collect").listFiles()!!.sortedBy { it.name }
        assertEquals(3, collected.size)
        val expected = listOf(3, 4, 5).map {
            String.format("kws_%013d.wav", 1_700_000_000_000L + it * 30_000L)
        }
        assertEquals(expected, collected.map { it.name })
        // A janela mais nova é a 5ª (i=4): WAV completo de 3 amostras PCM16 = 44 + 6 bytes.
        assertEquals(44 + 3 * 2, collected.last().length().toInt())
    }

    @Test
    fun `dump poda tmp orfao antigo tambem em diag e mantem tmp recente`() {
        val dir = File(tmp.root, "diag").apply { mkdirs() }
        val now = 1_700_000_000_000L
        val stale = File(dir, "outro.wav.tmp").apply { writeText("x"); setLastModified(now - WakeDiagRecorder.STALE_TMP_MS - 1) }
        val recent = File(dir, "recente.wav.tmp").apply { writeText("x"); setLastModified(now) }
        val recorder = WakeDiagRecorder(dir, nowMs = { now })
        assertTrue(recorder.record(floatArrayOf(0.1f, 0.2f, 0.3f), WakeDiagConfig(dump = true)))
        assertFalse(stale.exists())
        assertTrue(recent.exists())
        assertTrue(File(dir, WakeDiagRecorder.LAST_FILE).isFile)
    }

    @Test
    fun `collect poda tmp orfao antigo e mantem tmp recente`() {
        val dir = File(tmp.root, "diag")
        val now = 1_700_000_000_000L
        val collect = File(dir, "collect").apply { mkdirs() }
        val stale = File(collect, "kws_old.wav.tmp").apply { writeText("x"); setLastModified(now - WakeDiagRecorder.STALE_TMP_MS - 1) }
        val recent = File(collect, "kws_new.wav.tmp").apply { writeText("x"); setLastModified(now) }
        val recorder = WakeDiagRecorder(dir, nowMs = { now })
        assertTrue(recorder.record(floatArrayOf(0.1f, 0.2f, 0.3f), WakeDiagConfig(collect = true)))
        assertFalse(stale.exists())
        assertTrue(recent.exists())
    }

    @Test
    fun `wake conf parseia opt-in e limites de max_files`() {
        val c = WakeDiagConfig.parse("# comentario\nthreshold=0.35\ndump=true\ncollect=TRUE\nmax_files=20\n")
        assertEquals(WakeDiagConfig(threshold = 0.35f, dump = true, collect = true, maxCollectFiles = 20), c)
        val d = WakeDiagConfig.parse("dump=0\ncollect=0\nmax_files=0\n")
        assertEquals(WakeDiagConfig(maxCollectFiles = 1), d)
        assertEquals(WakeDiagConfig(dump = true, maxCollectFiles = 1000), WakeDiagConfig.parse("dump=1\nmax_files=99999\n"))
        assertFalse(WakeDiagConfig.parse("").audioDumpEnabled)
        assertFalse(WakeDiagConfig.parse("threshold=2\ncollect=0").audioDumpEnabled)
    }
}
