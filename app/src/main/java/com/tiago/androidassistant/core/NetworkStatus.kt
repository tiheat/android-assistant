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

class AndroidNetworkStatus(context: Context) : NetworkStatus {
    private val connectivityManager =
        context.applicationContext.getSystemService(ConnectivityManager::class.java)

    override fun isActiveNetworkMetered(): Boolean =
        runCatching { connectivityManager?.isActiveNetworkMetered == true }.getOrDefault(false)
}
