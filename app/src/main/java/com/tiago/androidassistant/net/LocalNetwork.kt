package com.tiago.androidassistant.net

import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import java.net.InetAddress

/**
 * Decide se a URL base aponta para a **rede local** (LAN), que no Android 17 (targetSdk 37) exige a
 * permissão de runtime `ACCESS_LOCAL_NETWORK` (grupo Dispositivos próximos).
 *
 * Contam como LAN: IPv4 RFC1918 (10/8, 172.16/12, 192.168/16), link-local (169.254/16, fe80::/10),
 * IPv6 ULA (fc00::/7) e nomes `.local` (mDNS). **Não** conta 100.64.0.0/10 (CGNAT/Tailscale): o
 * tráfego por interface de VPN é isento da permissão, e o Tailscale é o caminho usado fora de casa.
 * Nomes de DNS comuns (ex.: `litellm.casa.exemplo.com` apontando para 192.168.x) não dizem nada pelo
 * texto: [needsPermission] os resolve (bloqueante, chame fora da main) e vale se algum endereço for da
 * LAN. Falha de DNS conta como "não precisa" (o erro de DNS aparece por si).
 */
object LocalNetwork {
    fun isLocalNetworkUrl(baseUrl: String): Boolean {
        val host = baseUrl.trim().trimEnd('/').toHttpUrlOrNull()?.host ?: return false
        return isLocalNetworkHost(host)
    }

    fun isLocalNetworkHost(host: String): Boolean {
        val h = host.trim().trim('[', ']').lowercase()
        if (h.isEmpty()) return false
        if (h.endsWith(".local") || h.endsWith(".local.")) return true
        ipv4(h)?.let { (a, b) ->
            return a == 10 || (a == 172 && b in 16..31) || (a == 192 && b == 168) || (a == 169 && b == 254)
        }
        if (h.contains(':')) {
            return h.startsWith("fe8") || h.startsWith("fe9") || h.startsWith("fea") || h.startsWith("feb") ||
                h.startsWith("fc") || h.startsWith("fd")
        }
        return false
    }

    private fun ipv4(h: String): Pair<Int, Int>? {
        val parts = h.split('.')
        if (parts.size != 4) return null
        val n = parts.map { it.toIntOrNull()?.takeIf { v -> v in 0..255 } ?: return null }
        return n[0] to n[1]
    }

    /** Resolve [host] em endereços IP (bloqueante). Injetável para testes. */
    fun interface Resolver {
        fun resolve(host: String): List<InetAddress>
    }

    private val systemResolver = Resolver { InetAddress.getAllByName(it).toList() }

    /**
     * Precisa de ACCESS_LOCAL_NETWORK? Verdadeiro para hosts da LAN pelo texto ou para nomes de DNS que
     * resolvem para endereço da LAN. IP literal público, loopback e `*.ts.net` (VPN) nunca precisam.
     * **Bloqueante** (DNS): chame de um dispatcher de IO.
     */
    fun needsPermission(baseUrl: String, resolver: Resolver = systemResolver): Boolean {
        val host = baseUrl.trim().trimEnd('/').toHttpUrlOrNull()?.host ?: return false
        if (isLocalNetworkHost(host)) return true
        val h = host.trim('[', ']').lowercase().trimEnd('.')
        if (h.isEmpty() || h == "localhost" || h.contains(':') || ipv4(h) != null || h.endsWith(".ts.net")) return false
        return try {
            resolver.resolve(h).any { isLocalAddress(it) }
        } catch (_: Exception) {
            false
        }
    }

    private fun isLocalAddress(a: InetAddress): Boolean {
        if (a.isLoopbackAddress) return false
        if (a.isSiteLocalAddress || a.isLinkLocalAddress) return true
        val b = a.address
        return b.size == 16 && (b[0].toInt() and 0xFE) == 0xFC // ULA fc00::/7
    }
}
