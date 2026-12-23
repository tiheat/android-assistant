package com.tiago.androidassistant.audio.stt

import java.nio.ByteBuffer
import java.nio.ByteOrder

private const val WAV_HEADER_BYTES = 44

/**
 * WAV PCM 16 bits mono em memória (cabeçalho RIFF de 44 bytes + amostras little-endian).
 * [samples] em [-1, 1]; o que passar disso é saturado.
 */
fun encodeWav16(samples: FloatArray, sampleRate: Int = STT_SAMPLE_RATE): ByteArray {
    val dataBytes = samples.size * 2
    val data = ByteBuffer.allocate(WAV_HEADER_BYTES + dataBytes).order(ByteOrder.LITTLE_ENDIAN)
    data.put("RIFF".toByteArray()).putInt(36 + dataBytes).put("WAVE".toByteArray())
    data.put("fmt ".toByteArray()).putInt(16).putShort(1).putShort(1).putInt(sampleRate).putInt(sampleRate * 2)
        .putShort(2).putShort(16)
    data.put("data".toByteArray()).putInt(dataBytes)
    for (s in samples) data.putShort((s.coerceIn(-1f, 1f) * 32767).toInt().toShort())
    return data.array()
}
