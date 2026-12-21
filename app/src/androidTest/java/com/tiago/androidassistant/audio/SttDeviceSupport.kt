package com.tiago.androidassistant.audio

import android.content.Context
import android.os.Debug
import android.util.Log
import androidx.test.platform.app.InstrumentationRegistry
import com.tiago.androidassistant.audio.stt.STT_SAMPLE_RATE
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.random.Random

/** Tag única para filtrar no logcat: `adb logcat -s SttDevice`. */
const val TAG = "SttDevice"

fun log(msg: String) {
    Log.i(TAG, msg)
}

val targetContext: Context get() = InstrumentationRegistry.getInstrumentation().targetContext
private val testContext: Context get() = InstrumentationRegistry.getInstrumentation().context

/** Lê um WAV PCM16 mono 16 kHz dos assets do APK de teste como float [-1, 1]. */
fun readWavAsset(name: String): FloatArray {
    val bytes = testContext.assets.open(name).use { it.readBytes() }
    val buf = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)
    require(String(bytes, 0, 4) == "RIFF" && String(bytes, 8, 4) == "WAVE") { "$name não é WAV" }
    var pos = 12
    var channels = 0
    var rate = 0
    var bits = 0
    while (pos + 8 <= bytes.size) {
        val id = String(bytes, pos, 4)
        val size = buf.getInt(pos + 4)
        val body = pos + 8
        when (id) {
            "fmt " -> {
                channels = buf.getShort(body + 2).toInt()
                rate = buf.getInt(body + 4)
                bits = buf.getShort(body + 14).toInt()
            }
            "data" -> {
                require(channels == 1 && rate == STT_SAMPLE_RATE && bits == 16) {
                    "$name: esperado mono 16 kHz PCM16, veio ch=$channels rate=$rate bits=$bits"
                }
                val n = minOf(size, bytes.size - body) / 2
                return FloatArray(n) { buf.getShort(body + it * 2) / 32768f }
            }
        }
        pos = body + size + (size and 1)
    }
    error("$name sem chunk data")
}

fun silence(seconds: Float) = FloatArray((seconds * STT_SAMPLE_RATE).toInt())

/** Ruído branco de baixa amplitude (~ -50 dBFS RMS), simula sala silenciosa. */
fun lowNoise(seconds: Float, amplitude: Float = 0.003f, seed: Int = 42): FloatArray {
    val r = Random(seed)
    return FloatArray((seconds * STT_SAMPLE_RATE).toInt()) { (r.nextFloat() * 2 - 1) * amplitude }
}

fun concat(vararg parts: FloatArray): FloatArray {
    val out = FloatArray(parts.sumOf { it.size })
    var o = 0
    for (p in parts) {
        System.arraycopy(p, 0, out, o, p.size)
        o += p.size
    }
    return out
}

data class MemSnapshot(val pssKb: Int, val nativeHeapKb: Long) {
    override fun toString() = "PSS=${pssKb / 1024} MB nativeHeap=${nativeHeapKb / 1024} MB"
}

fun memSnapshot(): MemSnapshot {
    val mi = Debug.MemoryInfo()
    Debug.getMemoryInfo(mi)
    return MemSnapshot(mi.totalPss, Debug.getNativeHeapAllocatedSize() / 1024)
}

inline fun <T> timed(label: String, block: () -> T): Pair<T, Long> {
    val t0 = System.nanoTime()
    val r = block()
    val ms = (System.nanoTime() - t0) / 1_000_000
    log("$label: ${ms} ms")
    return r to ms
}
