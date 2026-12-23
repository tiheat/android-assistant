package com.tiago.androidassistant.ui.settings

import com.tiago.androidassistant.net.CleartextPolicy
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Porte do aviso de cleartext do PR #17 para o cartão de Conexão do Lume v2. */
class ConnectionWarningsTest {
    private val debug = CleartextPolicy(allowCleartext = true)
    private val release = CleartextPolicy(allowCleartext = false)

    @Test
    fun `debug avisa para http`() {
        assertTrue(ConnectionWarnings.showCleartextWarning("http://192.168.1.10:4000/v1", debug))
        assertTrue(ConnectionWarnings.showCleartextWarning("  http://host:4000 ", debug))
    }

    @Test
    fun `sem aviso para https, URL invalida ou release`() {
        assertFalse(ConnectionWarnings.showCleartextWarning("https://host/v1", debug))
        assertFalse(ConnectionWarnings.showCleartextWarning("nao e url", debug))
        // Em release o http:// vira erro (CLEARTEXT_NOT_ALLOWED), não aviso.
        assertFalse(ConnectionWarnings.showCleartextWarning("http://host:4000", release))
    }
}
