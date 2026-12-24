package com.tiago.androidassistant.net

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class LocalNetworkTest {
    @Test
    fun `faixas privadas e link-local contam como rede local`() {
        listOf("10.0.0.5", "172.16.1.1", "172.31.255.1", "192.168.1.20", "169.254.3.4", "casa.local", "[fe80::1]", "fd12:3456::1")
            .forEach { assertTrue(it, LocalNetwork.isLocalNetworkHost(it)) }
    }

    @Test
    fun `internet, tailscale e CGNAT nao contam`() {
        listOf("litellm.tail1234.ts.net", "api.openai.com", "100.101.102.103", "172.32.0.1", "172.15.0.1", "8.8.8.8", "2001:db8::1", "")
            .forEach { assertFalse(it, LocalNetwork.isLocalNetworkHost(it)) }
    }

    @Test
    fun `urls`() {
        assertTrue(LocalNetwork.isLocalNetworkUrl("http://192.168.0.10:4000/"))
        assertTrue(LocalNetwork.isLocalNetworkUrl("https://casa.local/v1"))
        assertFalse(LocalNetwork.isLocalNetworkUrl("https://litellm.ts.net"))
        assertFalse(LocalNetwork.isLocalNetworkUrl(""))
        assertFalse(LocalNetwork.isLocalNetworkUrl("não é url"))
    }
}
