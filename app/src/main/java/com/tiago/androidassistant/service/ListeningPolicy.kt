package com.tiago.androidassistant.service

/**
 * Regras do modo "escuta sempre ligada" (lógica pura, sem Android).
 *
 * - Sempre ligada: sobrevive a fechar o app (recentes), volta depois de boot, atualização
 *   do app e processo morto pelo sistema (START_STICKY), e tenta de novo se a sessão falhar
 *   (ex.: microfone ocupado por uma ligação).
 * - Sob demanda ("Iniciar escuta" com o modo desligado): vale enquanto o app está em uso;
 *   tirar o app dos recentes para a escuta e nada é restaurado.
 */
object ListeningPolicy {

    /** Primeira espera antes de tentar de novo; dobra a cada falha seguida. */
    const val RETRY_BASE_MS = 30_000L

    /** Teto da espera entre tentativas. */
    const val RETRY_MAX_MS = 10 * 60_000L

    /** Restaurar a escuta sem o usuário (boot, atualização, reinício sticky)? */
    fun shouldRestore(alwaysListening: Boolean, hasMicPermission: Boolean): Boolean =
        alwaysListening && hasMicPermission

    /** O usuário tirou o app dos recentes: parar a escuta? */
    fun stopOnTaskRemoved(alwaysListening: Boolean): Boolean = !alwaysListening

    /**
     * Espera antes da tentativa [attempt] (0 = primeira) depois de a sessão falhar, ou
     * `null` para não tentar (modo sob demanda, ou o usuário parou).
     */
    fun retryDelayMs(alwaysListening: Boolean, stoppedByUser: Boolean, attempt: Int): Long? {
        if (!alwaysListening || stoppedByUser) return null
        val shift = attempt.coerceIn(0, 20)
        return (RETRY_BASE_MS shl shift).coerceAtMost(RETRY_MAX_MS)
    }
}
