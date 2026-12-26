package com.tiago.androidassistant.audio.tts

import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.StateFlow

/** Eventos de ciclo de vida emitidos por um [SpeechSynthesizer]. */
sealed interface TtsEvent {
    /** Um trecho começou a ser falado. */
    data class UtteranceStarted(val utteranceId: String) : TtsEvent

    /** Um trecho terminou de ser falado. */
    data class UtteranceCompleted(val utteranceId: String) : TtsEvent

    /**
     * A fila esvaziou: todos os trechos enfileirados terminaram (com sucesso
     * ou erro). Não é emitido quando a fala é interrompida por `stop()`.
     */
    data object Completed : TtsEvent

    /**
     * Falha de inicialização, idioma indisponível ou erro ao falar um trecho.
     * Nunca deve derrubar o app.
     */
    data class Error(
        val message: String,
        val utteranceId: String? = null,
        val cause: Throwable? = null,
    ) : TtsEvent
}

/**
 * Contrato do sintetizador de fala.
 *
 * Implementações enfileiram os textos (um `speak` após o outro) e sinalizam a
 * conclusão da fila por [isSpeaking] (vira `false`) e por [TtsEvent.Completed]
 * em [events]. Nenhum método lança exceção de plataforma.
 */
interface SpeechSynthesizer {
    /** Eventos de progresso, conclusão e erro. Flow quente: colete antes de falar. */
    val events: Flow<TtsEvent>

    /** `true` quando o motor está inicializado e com idioma disponível. */
    val isReady: StateFlow<Boolean>

    /** `true` enquanto há texto enfileirado ou sendo falado. */
    val isSpeaking: StateFlow<Boolean>

    /** Enfileira [text] para falar; textos vazios/só espaços são ignorados. */
    fun speak(text: String)

    /** Interrompe a fala atual e descarta o que estava na fila. */
    fun stop()

    /** Libera o motor de fala. A instância não deve ser usada depois disso. */
    fun release()

    /**
     * Começo de um turno do assistente (issue #79, ADR 0006): tudo o que for falado até [endTurn]
     * (frase de espera, "Tentando de novo…", pergunta de confirmação, resposta final, avisos) deve
     * sair na mesma voz. [stop] no meio do turno não encerra o turno. Padrão: nada (um motor só).
     */
    fun beginTurn() {}

    /** Fim do turno aberto por [beginTurn]; as frases seguintes voltam a escolher o motor por trecho. */
    fun endTurn() {}
}
