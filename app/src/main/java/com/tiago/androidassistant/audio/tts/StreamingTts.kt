package com.tiago.androidassistant.audio.tts

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import java.util.concurrent.atomic.AtomicBoolean

/** Estados do [StreamingTts]. */
sealed interface StreamingTtsState {
    /** Nada foi iniciado ainda. */
    data object Idle : StreamingTtsState

    /** Consumindo deltas e/ou falando as frases enfileiradas. */
    data object Speaking : StreamingTtsState

    /** Stream terminou, o resto foi falado e a fila esvaziou. */
    data object Completed : StreamingTtsState

    /** Interrompido por [StreamingTts.stop] ou com o job cancelado. */
    data object Stopped : StreamingTtsState

    /** O stream de deltas lançou uma exceção; a fala foi interrompida. */
    data class Error(val message: String, val cause: Throwable? = null) : StreamingTtsState
}

/**
 * Fala em streaming: consome deltas de texto do LLM, fecha frases com
 * [SentenceChunker] e enfileira cada frase no [SpeechSynthesizer] enquanto o
 * stream ainda está correndo (sem esperar o fim da resposta).
 *
 * A conclusão da fala é exposta por [state] (`Completed`/`Stopped`/`Error`) e
 * pelo [Job] devolvido por [speak]. [stop] ou cancelar o job encerra a coleta
 * do stream e interrompe o sintetizador.
 */
class StreamingTts(
    private val synthesizer: SpeechSynthesizer,
    private val scope: CoroutineScope,
    private val chunker: SentenceChunker = SentenceChunker(),
    private val timeoutPolicy: TtsTimeoutPolicy = TtsTimeouts.Default,
) {
    private class Run {
        val stopRequested = AtomicBoolean(false)
        var job: Job? = null
    }

    private val lock = Any()
    private val chunkerLock = Any()
    private var activeRun: Run? = null

    private val _state = MutableStateFlow<StreamingTtsState>(StreamingTtsState.Idle)
    val state: StateFlow<StreamingTtsState> = _state.asStateFlow()

    /**
     * Inicia uma fala: consome [deltas] e devolve o [Job] correspondente.
     *
     * Se já houver uma fala ativa, ela é interrompida antes de começar esta.
     * O job só termina depois que o stream fecha, o resto do texto é falado e
     * a fila do sintetizador esvazia.
     */
    fun speak(deltas: Flow<String>): Job {
        val run = Run()
        val job = scope.launch(start = CoroutineStart.LAZY) { runSpeech(deltas, run) }
        run.job = job

        val previous: Run?
        synchronized(lock) {
            previous = activeRun
            activeRun = run
        }
        if (previous != null) {
            previous.stopRequested.set(true)
            previous.job?.cancel()
            synthesizer.stop()
        } else if (synthesizer.isSpeaking.value) {
            synthesizer.stop()
        }
        synchronized(chunkerLock) { chunker.flush() }

        job.invokeOnCompletion {
            synchronized(lock) {
                if (activeRun === run) activeRun = null
            }
        }
        if (run.stopRequested.get()) job.cancel() else job.start()
        return job
    }

    /** Interrompe a fala e a coleta do stream; o estado vira [StreamingTtsState.Stopped]. */
    fun stop() {
        val run: Run?
        val wasSpeaking: Boolean
        synchronized(lock) {
            run = activeRun
            activeRun = null
            wasSpeaking = _state.value == StreamingTtsState.Speaking
            if (run != null || wasSpeaking) _state.value = StreamingTtsState.Stopped
        }
        run?.stopRequested?.set(true)
        run?.job?.cancel()
        synthesizer.stop()
        synchronized(chunkerLock) { chunker.flush() }
    }

    private suspend fun runSpeech(deltas: Flow<String>, run: Run) {
        synchronized(lock) {
            if (activeRun !== run) return
            _state.value = StreamingTtsState.Speaking
        }
        try {
            var spokeAny = false
            var speechBudgetMs = 0L
            deltas.collect { delta ->
                currentCoroutineContext().ensureActive()
                if (run.stopRequested.get()) throw CancellationException("Fala interrompida")
                val sentences = synchronized(chunkerLock) { chunker.append(delta) }
                for (sentence in sentences) {
                    currentCoroutineContext().ensureActive()
                    if (run.stopRequested.get()) throw CancellationException("Fala interrompida")
                    val budgetMs = speakSanitized(sentence)
                    if (budgetMs > 0) {
                        spokeAny = true
                        speechBudgetMs += budgetMs
                    }
                }
            }
            currentCoroutineContext().ensureActive()
            val tail = synchronized(chunkerLock) { chunker.flush() }
            if (tail != null) {
                val budgetMs = speakSanitized(tail)
                if (budgetMs > 0) {
                    spokeAny = true
                    speechBudgetMs += budgetMs
                }
            }
            if (spokeAny || synthesizer.isSpeaking.value) {
                // Teto por trecho: cada frase enfileirada soma o seu prazo (proporcional ao
                // tamanho); se o sintetizador não emitir onDone/onError, não espera os 120 s
                // do controlador. O teto total de Thinking+Speaking continua valendo.
                val budgetMs = speechBudgetMs.coerceAtLeast(timeoutPolicy.minUtteranceTimeoutMs)
                val drained = withTimeoutOrNull(budgetMs) { synthesizer.isSpeaking.first { !it } }
                if (drained == null) {
                    timeoutSpeech(run)
                    return
                }
            }
            synchronized(lock) {
                if (activeRun === run) {
                    activeRun = null
                    _state.value = if (run.stopRequested.get()) {
                        StreamingTtsState.Stopped
                    } else {
                        StreamingTtsState.Completed
                    }
                }
            }
        } catch (e: CancellationException) {
            var shouldStopSynth = false
            synchronized(lock) {
                if (activeRun === run) {
                    activeRun = null
                    _state.value = StreamingTtsState.Stopped
                    shouldStopSynth = true
                }
            }
            if (shouldStopSynth) synthesizer.stop()
            if (!run.stopRequested.get()) throw e
        } catch (e: Throwable) {
            var shouldStopSynth = false
            synchronized(lock) {
                if (activeRun === run) {
                    activeRun = null
                    _state.value = StreamingTtsState.Error(
                        message = e.message ?: e.javaClass.simpleName,
                        cause = e,
                    )
                    shouldStopSynth = true
                }
            }
            if (shouldStopSynth) synthesizer.stop()
            throw e
        }
    }

    /** Encerra a espera quando o sintetizador não confirma o fim dentro do orçamento. */
    private fun timeoutSpeech(run: Run) {
        val active = synchronized(lock) {
            if (activeRun !== run) return
            activeRun = null
            _state.value = StreamingTtsState.Error(TtsTimeouts.SPEECH_DRAIN_TIMEOUT_MESSAGE)
            true
        }
        if (active) synthesizer.stop()
    }

    /** Sanitiza, divide trechos longos e enfileira; devolve o prazo somado dos trechos. */
    private fun speakSanitized(raw: String): Long {
        val text = SpeechTextSanitizer.sanitize(raw)
        if (text.isEmpty()) return 0L
        var budgetMs = 0L
        for (chunk in timeoutPolicy.splitForSpeech(text)) {
            synthesizer.speak(chunk)
            budgetMs += timeoutPolicy.utteranceTimeoutMs(chunk)
        }
        return budgetMs
    }
}
