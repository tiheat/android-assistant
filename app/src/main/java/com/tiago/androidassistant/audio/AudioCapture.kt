package com.tiago.androidassistant.audio

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.pm.PackageManager
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import android.os.Process
import android.util.Log
import androidx.core.content.ContextCompat
import com.tiago.androidassistant.audio.stt.STT_SAMPLE_RATE
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.util.concurrent.CopyOnWriteArrayList

/**
 * Um bloco de áudio capturado: PCM16 mono 16 kHz. [samples] (float em [-1, 1]) é
 * calculado uma vez e compartilhado entre os ouvintes. Imutável por contrato: os
 * ouvintes podem guardar a referência, mas não devem alterar os arrays.
 */
class AudioChunk(val pcm: ShortArray) {
    val samples: FloatArray by lazy { pcm16ToFloat(pcm) }
}

/** Ouvinte do fan-out; chamado na thread de captura — não bloqueie. */
fun interface AudioChunkListener {
    fun onChunk(chunk: AudioChunk)
}

enum class AudioCaptureError {
    /** RECORD_AUDIO não concedida. */
    PERMISSION_DENIED,

    /** AudioRecord não inicializou (parâmetros/mic indisponível). */
    INIT_FAILED,

    /** startRecording falhou ou o mic está ocupado por outro app. */
    START_FAILED,

    /** read() devolveu erro (ex.: ERROR_DEAD_OBJECT quando o servidor de áudio reinicia). */
    READ_FAILED,
}

sealed interface AudioCaptureState {
    data object Idle : AudioCaptureState
    data object Running : AudioCaptureState
    data class Error(val error: AudioCaptureError, val message: String) : AudioCaptureState
    data object Released : AudioCaptureState
}

/** Fonte PCM16 bloqueante (o `AudioRecord` em produção, fake nos testes). */
interface PcmSource {
    /** Começa a gravar; lança [AudioCaptureException] se não conseguir. */
    fun start()

    /** Bloqueia até ler amostras; devolve a quantidade lida ou um código de erro (< 0). */
    fun read(buffer: ShortArray, offset: Int, length: Int): Int

    /** Para a gravação (desbloqueia um [read] em curso). */
    fun stop()

    fun release()
}

class AudioCaptureException(val error: AudioCaptureError, message: String, cause: Throwable? = null) :
    Exception(message, cause)

/**
 * Captura de microfone com UM único `AudioRecord` (16 kHz, mono, PCM16) e fan-out para
 * vários ouvintes (wake word no idle; VAD/STT na conversa), em chunks de tamanho fixo
 * [chunkSamples] numa thread dedicada.
 *
 * - [start] é síncrono: checa a permissão, cria e inicia a fonte; falhas viram
 *   [AudioCaptureState.Error] e `false`.
 * - Erro de leitura encerra a captura e publica [AudioCaptureState.Error]; [start] de novo tenta reabrir.
 * - Exceção de um ouvinte não derruba a captura nem os outros ouvintes.
 * - [stop] pode ser chamado de dentro de um ouvinte (não espera a própria thread).
 */
class AudioCapture(
    private val sourceFactory: () -> PcmSource,
    private val hasPermission: () -> Boolean,
    val chunkSamples: Int = DEFAULT_CHUNK_SAMPLES,
    private val onThreadStart: () -> Unit = { Process.setThreadPriority(Process.THREAD_PRIORITY_URGENT_AUDIO) },
    private val onListenerError: (Throwable) -> Unit = { Log.w(TAG, "Ouvinte de áudio falhou", it) },
) {
    init {
        require(chunkSamples > 0) { "chunkSamples deve ser > 0" }
    }

    private val listeners = CopyOnWriteArrayList<AudioChunkListener>()
    private val lock = Any()
    private val _state = MutableStateFlow<AudioCaptureState>(AudioCaptureState.Idle)
    val state: StateFlow<AudioCaptureState> = _state.asStateFlow()

    private var worker: Worker? = null

    fun addListener(listener: AudioChunkListener) {
        listeners.addIfAbsent(listener)
    }

    fun removeListener(listener: AudioChunkListener) {
        listeners.remove(listener)
    }

    val isRunning: Boolean get() = synchronized(lock) { worker?.running == true }

    /** Inicia a captura; idempotente. Devolve `true` se está capturando. */
    fun start(): Boolean = synchronized(lock) {
        check(_state.value != AudioCaptureState.Released) { "AudioCapture já foi liberado" }
        if (worker?.running == true) return true
        worker?.let { joinUnlessSelf(it) }
        if (!hasPermission()) {
            return fail(AudioCaptureError.PERMISSION_DENIED, "Permissão RECORD_AUDIO não concedida")
        }
        val source = try {
            val s = sourceFactory()
            try {
                s.start()
            } catch (e: Exception) {
                runCatching { s.release() }
                throw e
            }
            s
        } catch (e: AudioCaptureException) {
            return fail(e.error, e.message ?: e.error.name)
        } catch (e: SecurityException) {
            return fail(AudioCaptureError.PERMISSION_DENIED, e.message ?: "SecurityException")
        } catch (e: Exception) {
            return fail(AudioCaptureError.START_FAILED, e.message ?: e.javaClass.simpleName)
        }
        val w = Worker(source)
        worker = w
        _state.value = AudioCaptureState.Running
        w.thread.start()
        true
    }

    /** Para a captura e libera o `AudioRecord`; os ouvintes continuam registrados. */
    fun stop() {
        val w = synchronized(lock) { worker } ?: return
        w.halt()
        joinUnlessSelf(w)
        synchronized(lock) {
            if (_state.value == AudioCaptureState.Running) _state.value = AudioCaptureState.Idle
        }
    }

    /** Para, remove os ouvintes e impede novos [start]. */
    fun release() {
        stop()
        listeners.clear()
        synchronized(lock) { _state.value = AudioCaptureState.Released }
    }

    private fun fail(error: AudioCaptureError, message: String): Boolean {
        _state.value = AudioCaptureState.Error(error, message)
        return false
    }

    private fun joinUnlessSelf(w: Worker) {
        if (Thread.currentThread() !== w.thread) w.thread.join(JOIN_TIMEOUT_MS)
    }

    private inner class Worker(private val source: PcmSource) {
        @Volatile
        var running = true
        private var released = false

        val thread = Thread(::loop, "AudioCapture")

        fun halt() {
            if (!running) return
            running = false
            // Desbloqueia um read() em curso; a liberação fica com a thread de captura.
            runCatching { source.stop() }
        }

        private fun loop() {
            runCatching(onThreadStart)
            val chunker = PcmChunker(chunkSamples)
            val buffer = ShortArray(chunkSamples)
            try {
                while (running) {
                    val n = source.read(buffer, 0, buffer.size)
                    if (!running) break
                    if (n < 0) {
                        running = false
                        synchronized(lock) {
                            _state.value = AudioCaptureState.Error(
                                AudioCaptureError.READ_FAILED,
                                "AudioRecord.read devolveu $n",
                            )
                        }
                        break
                    }
                    chunker.push(buffer, n, ::dispatch)
                }
            } catch (e: Exception) {
                running = false
                synchronized(lock) {
                    _state.value = AudioCaptureState.Error(
                        AudioCaptureError.READ_FAILED,
                        e.message ?: e.javaClass.simpleName,
                    )
                }
            } finally {
                runCatching { source.stop() }
                if (!released) {
                    released = true
                    runCatching { source.release() }
                }
            }
        }

        private fun dispatch(pcm: ShortArray) {
            val chunk = AudioChunk(pcm)
            for (listener in listeners) {
                if (!running) return
                try {
                    listener.onChunk(chunk)
                } catch (e: Exception) {
                    onListenerError(e)
                }
            }
        }
    }

    companion object {
        private const val TAG = "AudioCapture"
        private const val JOIN_TIMEOUT_MS = 2_000L

        /** 100 ms @ 16 kHz. */
        const val DEFAULT_CHUNK_SAMPLES = STT_SAMPLE_RATE / 10

        fun hasRecordPermission(context: Context): Boolean =
            ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) ==
                PackageManager.PERMISSION_GRANTED

        /** Captura real do microfone (fonte `VOICE_RECOGNITION`). */
        fun create(context: Context, chunkSamples: Int = DEFAULT_CHUNK_SAMPLES): AudioCapture {
            val app = context.applicationContext
            return AudioCapture(
                sourceFactory = { AudioRecordPcmSource(chunkSamples) },
                hasPermission = { hasRecordPermission(app) },
                chunkSamples = chunkSamples,
            )
        }
    }
}

/**
 * Junta leituras de tamanho variável em chunks de exatamente [chunkSize] amostras
 * (cada chunk é um array novo). O resto fica pendente para a próxima leitura.
 */
class PcmChunker(private val chunkSize: Int) {
    init {
        require(chunkSize > 0) { "chunkSize deve ser > 0" }
    }

    private var pending = ShortArray(chunkSize)
    private var filled = 0

    /** Amostras guardadas que ainda não formam um chunk. */
    val pendingSamples: Int get() = filled

    fun push(src: ShortArray, length: Int, emit: (ShortArray) -> Unit) {
        require(length in 0..src.size) { "length fora do array" }
        var offset = 0
        while (offset < length) {
            val n = minOf(chunkSize - filled, length - offset)
            System.arraycopy(src, offset, pending, filled, n)
            filled += n
            offset += n
            if (filled == chunkSize) {
                val out = pending
                pending = ShortArray(chunkSize)
                filled = 0
                emit(out)
            }
        }
    }

    fun clear() {
        filled = 0
    }
}

/** PCM16 → float em [-1, 1). */
fun pcm16ToFloat(pcm: ShortArray): FloatArray = FloatArray(pcm.size) { pcm[it] / 32768f }

/** `AudioRecord` 16 kHz mono PCM16. A permissão é checada pelo [AudioCapture] antes. */
internal class AudioRecordPcmSource(chunkSamples: Int) : PcmSource {
    private val record: AudioRecord

    init {
        val min = AudioRecord.getMinBufferSize(STT_SAMPLE_RATE, CHANNEL, ENCODING)
        if (min <= 0) {
            throw AudioCaptureException(AudioCaptureError.INIT_FAILED, "getMinBufferSize devolveu $min")
        }
        // Folga para a thread atrasar sem perder áudio: >= 4 chunks.
        val bytes = maxOf(min, chunkSamples * 2 * 4)
        record = createRecord(bytes)
        if (record.state != AudioRecord.STATE_INITIALIZED) {
            record.release()
            throw AudioCaptureException(AudioCaptureError.INIT_FAILED, "AudioRecord não inicializou")
        }
    }

    @SuppressLint("MissingPermission") // checada pelo AudioCapture
    private fun createRecord(bytes: Int) = AudioRecord(
        MediaRecorder.AudioSource.VOICE_RECOGNITION,
        STT_SAMPLE_RATE,
        CHANNEL,
        ENCODING,
        bytes,
    )

    override fun start() {
        try {
            record.startRecording()
        } catch (e: IllegalStateException) {
            record.release()
            throw AudioCaptureException(AudioCaptureError.START_FAILED, "startRecording falhou", e)
        }
        if (record.recordingState != AudioRecord.RECORDSTATE_RECORDING) {
            record.release()
            throw AudioCaptureException(
                AudioCaptureError.START_FAILED,
                "Microfone indisponível (em uso por outro app?)",
            )
        }
    }

    override fun read(buffer: ShortArray, offset: Int, length: Int): Int =
        record.read(buffer, offset, length)

    override fun stop() {
        if (record.recordingState == AudioRecord.RECORDSTATE_RECORDING) record.stop()
    }

    override fun release() = record.release()

    private companion object {
        const val CHANNEL = AudioFormat.CHANNEL_IN_MONO
        const val ENCODING = AudioFormat.ENCODING_PCM_16BIT
    }
}
