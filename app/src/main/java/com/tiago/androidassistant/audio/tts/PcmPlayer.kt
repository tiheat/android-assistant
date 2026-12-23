package com.tiago.androidassistant.audio.tts

import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import kotlin.coroutines.coroutineContext

/** Toca PCM 16-bit mono. [play] só volta quando o áudio terminou de sair (ou foi parado). */
interface PcmPlayer {
    suspend fun play(pcm: ByteArray)

    /** Corta o áudio na hora; um [play] em andamento volta logo. */
    fun stop()

    fun release()
}

/**
 * [PcmPlayer] com um [AudioTrack] em `MODE_STREAM` (`USAGE_ASSISTANT`/fala, o mesmo uso do
 * foco de áudio do app). O track fica aberto entre frases seguidas, para não haver estalo
 * nem silêncio extra, e é liberado em [stop].
 */
class AndroidPcmPlayer(
    private val sampleRate: Int = RemoteSpeechClient.SAMPLE_RATE,
) : PcmPlayer {
    private val lock = Any()
    private var track: AudioTrack? = null
    private var framesWritten = 0L
    private var generation = 0L

    override suspend fun play(pcm: ByteArray) {
        if (pcm.size < 2) return
        var gen = -1L
        try {
            playOnIo(pcm) { gen = it }
        } catch (e: CancellationException) {
            // Cancelado no meio: o track aberto por esta geração não pode ficar tocando.
            if (synchronized(lock) { generation == gen }) stop()
            throw e
        }
    }

    private suspend fun playOnIo(pcm: ByteArray, onGeneration: (Long) -> Unit) {
        withContext(Dispatchers.IO) {
            coroutineContext.ensureActive()
            val (audio, gen) = synchronized(lock) { (track ?: open().also { track = it }) to generation }
            onGeneration(gen)
            var offset = 0
            while (offset < pcm.size) {
                coroutineContext.ensureActive()
                if (synchronized(lock) { generation != gen }) return@withContext
                val n = try {
                    audio.write(pcm, offset, minOf(WRITE_CHUNK_BYTES, pcm.size - offset))
                } catch (e: IllegalStateException) {
                    if (synchronized(lock) { generation != gen }) return@withContext
                    throw e
                }
                if (n < 0) {
                    if (synchronized(lock) { generation != gen }) return@withContext
                    error("AudioTrack.write falhou ($n)")
                }
                offset += n
            }
            val target = synchronized(lock) {
                if (generation != gen) return@withContext
                framesWritten += pcm.size / 2
                framesWritten
            }
            // Espera o áudio sair do alto-falante: o fim da frase define a ordem/isSpeaking.
            var lastHead = -1L
            var stalledMs = 0L
            while (true) {
                coroutineContext.ensureActive()
                if (synchronized(lock) { generation != gen }) return@withContext
                val head = runCatching { audio.playbackHeadPosition.toLong() and 0xFFFFFFFFL }
                    .getOrElse { return@withContext }
                if (head >= target) break
                if (head == lastHead) stalledMs += POLL_MS else stalledMs = 0
                if (stalledMs > STALL_LIMIT_MS) break
                lastHead = head
                delay(POLL_MS)
            }
        }
    }

    private fun open(): AudioTrack {
        val minBuffer = AudioTrack.getMinBufferSize(
            sampleRate,
            AudioFormat.CHANNEL_OUT_MONO,
            AudioFormat.ENCODING_PCM_16BIT,
        )
        val audio = AudioTrack.Builder()
            .setAudioAttributes(
                AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_ASSISTANT)
                    .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                    .build(),
            )
            .setAudioFormat(
                AudioFormat.Builder()
                    .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                    .setSampleRate(sampleRate)
                    .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
                    .build(),
            )
            .setTransferMode(AudioTrack.MODE_STREAM)
            .setBufferSizeInBytes(maxOf(minBuffer, sampleRate / 5 * 2))
            .build()
        if (audio.state != AudioTrack.STATE_INITIALIZED) {
            runCatching { audio.release() }
            error("AudioTrack não inicializou")
        }
        framesWritten = 0
        audio.play()
        return audio
    }

    override fun stop() {
        val audio = synchronized(lock) {
            generation++
            framesWritten = 0
            track.also { track = null }
        } ?: return
        runCatching { audio.pause() }
        runCatching { audio.flush() }
        runCatching { audio.stop() }
        runCatching { audio.release() }
    }

    override fun release() = stop()

    private companion object {
        const val WRITE_CHUNK_BYTES = 4_800 // 100 ms a 24 kHz
        const val POLL_MS = 20L
        const val STALL_LIMIT_MS = 1_000L
    }
}
