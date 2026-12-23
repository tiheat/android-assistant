package com.tiago.androidassistant.core

import android.content.Context
import android.net.ConnectivityManager

/**
 * Estado da rede ativa para o download dos modelos (~108 MB). Abstraído para testar a
 * política sem Android: implementação real consulta `ConnectivityManager.isActiveNetworkMetered`.
 */
fun interface NetworkStatus {
    /** `true` se a rede ativa é medida (4G/5G/hotspot com tarifa); `false` para Wi-Fi/não medida. */
    fun isActiveNetworkMetered(): Boolean

    companion object {
        val Unmetered = NetworkStatus { false }
        val Metered = NetworkStatus { true }
    }
}

class AndroidNetworkStatus internal constructor(
    private val readMetered: () -> Boolean?,
) : NetworkStatus {

    constructor(context: Context) : this({
        context.applicationContext.getSystemService(ConnectivityManager::class.java)
            ?.isActiveNetworkMetered
    })

    /**
     * Fail-closed: só considera rede não medida com confirmação positiva (`false`). Sem
     * ConnectivityManager, sem permissão ou exceção, trata como medida e não baixa sozinho.
     */
    override fun isActiveNetworkMetered(): Boolean =
        runCatching { readMetered() }.getOrNull() != false
}
