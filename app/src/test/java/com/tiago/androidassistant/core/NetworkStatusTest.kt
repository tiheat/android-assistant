package com.tiago.androidassistant.core

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class NetworkStatusTest {

    @Test
    fun `so libera rede nao medida com confirmacao positiva`() {
        assertFalse(AndroidNetworkStatus { false }.isActiveNetworkMetered())
        assertTrue(AndroidNetworkStatus { true }.isActiveNetworkMetered())
    }

    @Test
    fun `fail closed quando o estado da rede e desconhecido ou falha`() {
        assertTrue("sem ConnectivityManager/confirmacao", AndroidNetworkStatus { null }.isActiveNetworkMetered())
        assertTrue(
            "excecao na consulta",
            AndroidNetworkStatus { throw SecurityException("sem ACCESS_NETWORK_STATE") }.isActiveNetworkMetered(),
        )
    }
}
