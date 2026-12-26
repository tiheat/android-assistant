package com.tiago.androidassistant.core

import java.text.Normalizer

/** Resposta à pergunta de confirmação de uma ação sensível (ADR 0026). */
enum class ConfirmationAnswer {
    YES,
    NO,

    /** Nada reconhecível, resposta longa, eco da pergunta ou sim e não juntos: conta como não. */
    AMBIGUOUS,

    /** Ninguém falou na janela (ou o microfone/reconhecimento falhou): conta como não. */
    SILENCE,
    ;

    val approved: Boolean get() = this == YES
}

/**
 * Reconhece o "sim"/"não" curto transcrito no aparelho. Conservador: só respostas curtas
 * ([MAX_WORDS] palavras) com uma palavra de sim e nenhuma de não; o resto é [ConfirmationAnswer.AMBIGUOUS].
 *
 * Eco do TTS: a pergunta termina com "Diga sim ou não", então um eco transcrito traz as duas
 * palavras (ambíguo) ou passa do limite de palavras. As frases típicas do Whisper no silêncio
 * ("Obrigado.", "Legendas…") não batem com nada.
 */
object VoiceConfirmation {
    const val MAX_WORDS = 4

    private val YES = setOf("sim", "pode", "confirmo", "confirma", "confirmado", "claro", "isso", "manda", "faz", "faca", "quero", "ok", "okay", "positivo")
    private val NO = setOf("nao", "cancela", "cancelar", "para", "pare", "negativo", "nunca", "deixa", "esquece", "nada", "espera")

    /** Palavras que podem acompanhar o sim/não sem mudar o sentido ("pode sim", "sim, por favor"). */
    private val FILLER = setOf("por", "favor", "lume", "e", "o", "a", "agora", "mesmo", "obrigado", "obrigada", "ta", "tudo", "bem", "certo")

    fun parse(transcript: String?): ConfirmationAnswer {
        if (transcript.isNullOrBlank()) return ConfirmationAnswer.SILENCE
        val words = normalize(transcript).split(' ').filter { it.isNotEmpty() }
        if (words.isEmpty()) return ConfirmationAnswer.SILENCE
        if (words.size > MAX_WORDS) return ConfirmationAnswer.AMBIGUOUS
        val yes = words.any { it in YES }
        val no = words.any { it in NO }
        // Palavra estranha numa resposta curta ("sim garagem"? "isso não") = não arrisca.
        val unknown = words.any { it !in YES && it !in NO && it !in FILLER }
        return when {
            yes && !no && !unknown -> ConfirmationAnswer.YES
            no && !yes -> ConfirmationAnswer.NO
            else -> ConfirmationAnswer.AMBIGUOUS
        }
    }

    private fun normalize(text: String): String =
        Normalizer.normalize(text.lowercase(), Normalizer.Form.NFD)
            .replace(Regex("\\p{M}+"), "")
            .replace(Regex("[^a-z0-9 ]"), " ")
            .replace(Regex("\\s+"), " ")
            .trim()
}

/**
 * Pedido que o usuário fez com o celular bloqueado e que precisa de desbloqueio (Fase 3, ADR 0026).
 * Guarda só o **texto original** (o pedido é replanejado do zero no turno desbloqueado, nunca com
 * argumentos antigos), o motivo falado, o período de bloqueio em que nasceu e o prazo.
 */
data class PendingUnlock(
    val id: Long,
    val text: String,
    val reason: String,
    /** [DeviceLock.lockPeriod] do turno bloqueado que criou o pedido. */
    val lockPeriod: Long,
    val createdAtMs: Long,
    val expiresAtMs: Long,
    /** Como o pedido original chegou: a retomada só fala se ele foi por voz (ADR 0031). */
    val modality: InputModality = InputModality.VOICE,
) {
    fun isExpired(nowMs: Long): Boolean = nowMs >= expiresAtMs

    /**
     * Desbloqueio vale para este pedido: dentro do prazo e no mesmo período de bloqueio — o
     * período atual é o do pedido ou o seguinte (o próprio `ACTION_USER_PRESENT` encerra o
     * período; a tela apagada no meio descarta o pedido antes, ver [AssistantController.onScreenOff]).
     */
    fun matches(nowMs: Long, currentPeriod: Long?): Boolean =
        !isExpired(nowMs) && currentPeriod != null && currentPeriod - lockPeriod in 0L..1L
}

/** De onde veio o aviso de desbloqueio (log/diagnóstico; os dois caminhos valem igual). */
enum class UnlockSource { KEYGUARD_CALLBACK, USER_PRESENT }
