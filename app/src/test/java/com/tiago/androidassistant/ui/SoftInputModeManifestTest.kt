package com.tiago.androidassistant.ui

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * Regressão do teclado (ADR 0022): a [com.tiago.androidassistant.MainActivity] trata o IME só por
 * `imePadding()`; sem `adjustNothing` o sistema também redimensiona a janela (targetSdk 37) e o
 * recuo do teclado é aplicado duas vezes (topo cortado e vazio acima do teclado).
 */
class SoftInputModeManifestTest {
    @Test
    fun mainActivityNaoRedimensionaAJanelaComOTeclado() {
        val manifest = listOf("src/main/AndroidManifest.xml", "app/src/main/AndroidManifest.xml")
            .map(::File).first { it.exists() }.readText()
        val block = Regex("""<activity\s[^>]*android:name="\.MainActivity"[^>]*>""").find(manifest)?.value
        requireNotNull(block) { "MainActivity não encontrada no manifest" }
        val mode = Regex("""android:windowSoftInputMode="([^"]+)"""").find(block)?.groupValues?.get(1)
        assertEquals("adjustNothing", mode)
    }
}
