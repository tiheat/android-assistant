package com.tiago.androidassistant.net

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.net.InetAddress
import java.net.UnknownHostException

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

    private fun resolver(vararg ip: String) = LocalNetwork.Resolver { ip.map { InetAddress.getByName(it) } }

    @Test
    fun `hostname DNS que resolve para a LAN precisa da permissao`() {
        val url = "https://litellm.home.tieuil.com.br"
        assertTrue(LocalNetwork.needsPermission(url, resolver("192.168.31.242")))
        assertTrue(LocalNetwork.needsPermission(url, resolver("8.8.8.8", "10.0.0.2")))
        assertTrue(LocalNetwork.needsPermission(url, resolver("fd12:3456::1")))
        assertTrue(LocalNetwork.needsPermission(url, resolver("fe80::1")))
    }

    @Test
    fun `hostname publico, loopback, VPN e falha de DNS nao precisam`() {
        val never = LocalNetwork.Resolver { error("nao deveria resolver") }
        assertFalse(LocalNetwork.needsPermission("https://api.openai.com", resolver("104.18.1.1")))
        assertFalse(LocalNetwork.needsPermission("https://x.example.com", resolver("127.0.0.1")))
        assertFalse(LocalNetwork.needsPermission("https://x.example.com", resolver("100.101.102.103")))
        assertFalse(LocalNetwork.needsPermission("https://x.example.com", LocalNetwork.Resolver { throw UnknownHostException() }))
        assertFalse(LocalNetwork.needsPermission("https://litellm.tail1.ts.net", never))
        assertFalse(LocalNetwork.needsPermission("https://localhost:4000", never))
        assertFalse(LocalNetwork.needsPermission("https://8.8.8.8", never))
        assertFalse(LocalNetwork.needsPermission("https://[2001:db8::1]", never))
        assertFalse(LocalNetwork.needsPermission("", never))
    }

    @Test
    fun `IP privado e local dispensam DNS`() {
        val never = LocalNetwork.Resolver { error("nao deveria resolver") }
        assertTrue(LocalNetwork.needsPermission("http://192.168.0.10:4000", never))
        assertTrue(LocalNetwork.needsPermission("https://casa.local", never))
    }
}
