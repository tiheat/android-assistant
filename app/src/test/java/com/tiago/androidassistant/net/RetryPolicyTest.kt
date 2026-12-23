package com.tiago.androidassistant.net

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.EOFException
import java.net.ConnectException
import java.net.SocketTimeoutException
import java.net.UnknownHostException

class RetryPolicyTest {
    private val full = RetryPolicy(random = { 1.0 })
    private val half = RetryPolicy(random = { 0.0 })

    @Test
    fun `backoff exponencial com teto e jitter`() {
        assertEquals(1_000, full.backoffMs(1))
        assertEquals(2_000, full.backoffMs(2))
        assertEquals(4_000, full.backoffMs(3))
        assertEquals(4_000, full.backoffMs(9))
        assertEquals(500, half.backoffMs(1))
        assertEquals(2_000, half.backoffMs(9))
    }

    @Test
    fun `so 429 e 5xx transitorios repetem e so uma vez`() {
        for (s in listOf(429, 500, 502, 503, 504)) assertTrue("$s", full.httpDelayMs(s, null, 1) != null)
        for (s in listOf(400, 401, 403, 404, 408, 422, 501)) assertNull("$s", full.httpDelayMs(s, null, 1))
        assertNull("segundo retry não existe", full.httpDelayMs(503, null, 2))
        assertNull(RetryPolicy.None.httpDelayMs(503, null, 1))
    }

    @Test
    fun `429 sem Retry-After espera 2 s e com Retry-After respeita ate 10 s`() {
        assertEquals(2_000L, full.httpDelayMs(429, null, 1))
        assertEquals(3_000L, full.httpDelayMs(429, "3", 1))
        assertEquals(10_000L, full.httpDelayMs(503, "10", 1))
        assertNull(full.httpDelayMs(429, "11", 1))
        assertEquals(1_000L, full.httpDelayMs(503, "garbage", 1))
    }

    @Test
    fun `Retry-After em data HTTP`() {
        val now = 1_000_000_000_000L
        val date = java.text.SimpleDateFormat("EEE, dd MMM yyyy HH:mm:ss 'GMT'", java.util.Locale.US)
            .apply { timeZone = java.util.TimeZone.getTimeZone("GMT") }.format(java.util.Date(now + 5_000))
        assertEquals(5_000L, RetryPolicy.parseRetryAfterMs(date, now))
        assertNull(RetryPolicy.parseRetryAfterMs("-1"))
        assertNull(RetryPolicy.parseRetryAfterMs(null))
    }

    @Test
    fun `so falhas de conexao sem envio repetem`() {
        assertTrue(RetryPolicy.isConnectFailure(UnknownHostException("x")))
        assertTrue(RetryPolicy.isConnectFailure(ConnectException("refused")))
        assertTrue(RetryPolicy.isConnectFailure(SocketTimeoutException("connect timed out")))
        assertFalse("read timeout nunca repete", RetryPolicy.isConnectFailure(SocketTimeoutException("timeout")))
        assertFalse(RetryPolicy.isConnectFailure(EOFException()))
        assertNull(full.ioDelayMs(EOFException(), 1))
        assertNull(full.ioDelayMs(ConnectException(), 2))
    }

    @Test
    fun `orcamento total impede dormir alem do teto`() {
        var now = 0L
        val p = RetryPolicy(totalBudgetMs = 10_000, nowMs = { now })
        now = 5_000
        assertTrue(p.fitsBudget(0, 2_000, 2_000))
        assertFalse(p.fitsBudget(0, 4_000, 2_000))
    }
}
