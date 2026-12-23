package com.tiago.androidassistant.net

import kotlinx.coroutines.delay
import java.net.ConnectException
import java.net.NoRouteToHostException
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import java.text.SimpleDateFormat
import java.util.Locale
import java.util.TimeZone
import javax.net.ssl.SSLException
import kotlin.math.min
import kotlin.random.Random

/**
 * Política de retry do app (ADR 0020). Vale só para o que é seguro repetir: chamadas que
 * falharam **antes de o servidor devolver qualquer resposta aproveitável**. O reenvio de conexão
 * velha do pool continua com o OkHttp (`retryOnConnectionFailure=true`), fora desta política.
 *
 * - [maxRetries]: repetições além da 1ª tentativa (chat: 1).
 * - Backoff exponencial com jitter: `min(cap, base * 2^(n-1))` sorteado em [50%, 100%].
 * - [maxRetryAfterMs]: `Retry-After` maior que isso desiste do retry (falha na hora).
 * - [rateLimitDefaultDelayMs]: espera do 429 sem `Retry-After`.
 * - [totalBudgetMs]: não dorme se a espera mais a nova tentativa estourariam o orçamento.
 */
data class RetryPolicy(
    val maxRetries: Int = 1,
    val baseDelayMs: Long = 1_000,
    val capDelayMs: Long = 4_000,
    val maxRetryAfterMs: Long = 10_000,
    val rateLimitDefaultDelayMs: Long = 2_000,
    val totalBudgetMs: Long = 120_000,
    val random: () -> Double = { Random.nextDouble() },
    val sleep: suspend (Long) -> Unit = { delay(it) },
    val nowMs: () -> Long = { System.nanoTime() / 1_000_000 },
) {
    /** Atraso do retry [retryNumber] (1 = primeiro retry), com jitter. */
    fun backoffMs(retryNumber: Int): Long {
        val exp = baseDelayMs * (1L shl (retryNumber - 1).coerceIn(0, 20))
        val capped = min(capDelayMs, exp)
        return (capped * (0.5 + 0.5 * random().coerceIn(0.0, 1.0))).toLong()
    }

    /**
     * Decide a espera antes de repetir uma resposta HTTP [status]; null = não repetir.
     * Só 429 e 5xx (exceto 501) são transitórios; o resto (401/403/400/404/422...) nunca repete.
     */
    fun httpDelayMs(status: Int, retryAfterHeader: String?, retryNumber: Int): Long? {
        val transient = status == 429 || (status in 500..599 && status != 501)
        if (!transient || retryNumber > maxRetries) return null
        val retryAfter = parseRetryAfterMs(retryAfterHeader)
        return when {
            retryAfter != null -> if (retryAfter > maxRetryAfterMs) null else retryAfter
            status == 429 -> rateLimitDefaultDelayMs
            else -> backoffMs(retryNumber)
        }
    }

    /**
     * Espera antes de repetir uma falha de I/O [error]; null = não repetir. [requestSent] diz se a
     * requisição chegou a ser escrita numa conexão (a cadeia de rede do OkHttp foi alcançada): aí
     * o servidor pode ter começado a gerar e **não** se repete (read timeout, reset depois do
     * envio). Só falha anterior ao envio (DNS, recusada, sem rota, timeout de connect) repete.
     */
    fun ioDelayMs(error: java.io.IOException, retryNumber: Int, requestSent: Boolean): Long? =
        if (retryNumber <= maxRetries && !requestSent && isRetryableBeforeSend(error)) backoffMs(retryNumber) else null

    /**
     * Há tempo para dormir [waitMs] e ainda tentar de novo (com [attemptMs] para a tentativa)?
     * [budgetMs] é o teto do turno (ex.: `replyTimeoutMs`); padrão: [totalBudgetMs].
     */
    fun fitsBudget(startedAtMs: Long, waitMs: Long, attemptMs: Long, budgetMs: Long = totalBudgetMs): Boolean =
        nowMs() - startedAtMs + waitMs + attemptMs <= budgetMs

    companion object {
        /** Sem retry do app (só o reenvio do transporte). */
        val None = RetryPolicy(maxRetries = 0)

        /** Chat: 1 retry antes de qualquer resposta (ADR 0020). */
        val Chat = RetryPolicy()

        /**
         * Falha de I/O que vale repetir **se a requisição não foi enviada**. Erro de TLS
         * (certificado, handshake) é determinístico e não repete; cancelamento nunca chega aqui.
         */
        internal fun isRetryableBeforeSend(e: java.io.IOException): Boolean = when (e) {
            is SSLException -> false
            is UnknownHostException, is ConnectException, is NoRouteToHostException, is SocketTimeoutException -> true
            else -> false
        }

        /** `Retry-After` em segundos ou data HTTP, em ms; null se ausente/inválido. */
        fun parseRetryAfterMs(value: String?, nowMs: Long = System.currentTimeMillis()): Long? {
            val v = value?.trim().orEmpty()
            if (v.isEmpty()) return null
            v.toLongOrNull()?.let { return if (it < 0) null else it * 1_000 }
            val format = SimpleDateFormat("EEE, dd MMM yyyy HH:mm:ss zzz", Locale.US)
                .apply { timeZone = TimeZone.getTimeZone("GMT") }
            val date = runCatching { format.parse(v) }.getOrNull() ?: return null
            return (date.time - nowMs).coerceAtLeast(0)
        }
    }
}
