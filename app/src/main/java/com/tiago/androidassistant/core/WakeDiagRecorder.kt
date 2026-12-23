package com.tiago.androidassistant.core

import java.io.File
import java.util.Locale

/**
 * Armazena os WAVs de diagnóstico da wake word em `files/diag` somente com opt-in explícito
 * em [WakeDiagConfig] (`dump=1` e/ou `collect=1`). Sem opt-in não cria nem regrava arquivo e
 * apaga o `kws_last.wav` (e `.tmp`) legado de builds debug antigas; `collect/` já era opt-in e
 * é preservado.
 *
 * - `dump=1`: mantém só `kws_last.wav` (últimos 30 s, ~0,92 MiB), sobrescrito atomicamente
 *   via `.tmp` a cada janela; não cresce com o tempo.
 * - `collect=1`: além do `kws_last.wav`, grava cada janela em
 *   `collect/kws_<epochMs>.wav` e poda as mais antigas para respeitar
 *   [WakeDiagConfig.maxCollectFiles] (padrão 60 ≈ 55 MiB).
 * - `.tmp` órfãos com mais de [STALE_TMP_MS] são removidos em `diag/` e em `collect/`.
 * - `threshold` sozinho não grava áudio.
 */
class WakeDiagRecorder(
    private val diagDir: File,
    private val nowMs: () -> Long = System::currentTimeMillis,
) {
    /** Chama [writeWav16] e a poda; devolve `true` se gravou (houve opt-in). */
    fun record(samples: FloatArray, config: WakeDiagConfig): Boolean {
        if (!config.audioDumpEnabled) {
            // Build debug antiga gravava áudio ambiente por padrão; não deixe o legado no disco.
            File(diagDir, LAST_FILE).delete()
            File(diagDir, "$LAST_FILE.tmp").delete()
            cleanupStaleTmp(diagDir)
            return false
        }
        writeWav16(File(diagDir, LAST_FILE), samples)
        cleanupStaleTmp(diagDir)
        if (!config.collect) return true
        val dir = File(diagDir, COLLECT_DIR)
        // 13 dígitos fixos: ordem lexicográfica == ordem cronológica.
        val name = String.format(Locale.ROOT, "kws_%013d.wav", nowMs())
        writeWav16(File(dir, name), samples)
        prune(dir, config.maxCollectFiles)
        return true
    }

    private fun prune(dir: File, maxFiles: Int) {
        dir.listFiles { f -> f.isFile && f.name.endsWith(".wav") }
            ?.sortedWith(compareByDescending<File> { it.name }.thenByDescending { it.lastModified() })
            ?.drop(maxFiles)
            ?.forEach { it.delete() }
        cleanupStaleTmp(dir)
    }

    private fun cleanupStaleTmp(dir: File) {
        dir.listFiles { f -> f.isFile && f.name.endsWith(".tmp") }
            ?.filter { it.lastModified() < nowMs() - STALE_TMP_MS }
            ?.forEach { it.delete() }
    }

    companion object {
        const val LAST_FILE = "kws_last.wav"
        const val COLLECT_DIR = "collect"
        const val STALE_TMP_MS = 10 * 60 * 1000L
    }
}
