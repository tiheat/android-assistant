package com.tiago.androidassistant.audio.wake

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.float
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.Base64

/**
 * Golden files do microWakeWord gerados pela referência Python (`tools/wakeword/golden.py`:
 * pymicro-features 2.0.2 + ai-edge-litert 2.5.0, o mesmo caminho do `evaluate.py`) sobre os
 * WAVs de `androidTest/assets/wake` (TTS Kokoro-82M, Apache-2.0; sem áudio de usuário).
 */
object MwwGolden {
    val ASSETS = File("src/androidTest/assets/wake")
    val MODEL = File("src/main/assets/${MicroWakeWordModel.ASSET_PATH}")

    data class Clip(
        val name: String,
        val frames: Int,
        /** frames × 40 valores uint16. */
        val features: IntArray,
        /** Entradas int8 de cada inferência (3 × 40). */
        val inputs: ByteArray,
        val rawU8: IntArray,
        val probabilities: FloatArray,
        val scores: FloatArray,
        val maxScore: Float,
    )

    val clips: List<Clip> by lazy {
        // Um golden só, nos assets do androidTest (também lido pelo MicroWakeWordDeviceTest).
        val text = File(ASSETS, "mww_v3_golden.json").readText()
        Json.parseToJsonElement(text).jsonObject.map { (name, v) -> parse(name, v.jsonObject) }
    }

    private fun parse(name: String, o: JsonObject): Clip {
        val dec = Base64.getDecoder()
        val featBytes = ByteBuffer.wrap(dec.decode(o.getValue("features_u16_b64").jsonPrimitive.content))
            .order(ByteOrder.LITTLE_ENDIAN)
        val features = IntArray(featBytes.remaining() / 2) { featBytes.getShort().toInt() and 0xFFFF }
        return Clip(
            name = name,
            frames = o.getValue("frames").jsonPrimitive.int,
            features = features,
            inputs = dec.decode(o.getValue("inputs_i8_b64").jsonPrimitive.content),
            rawU8 = o.getValue("raw_u8").jsonArray.map { it.jsonPrimitive.int }.toIntArray(),
            probabilities = o.getValue("probabilities").jsonArray.map { it.jsonPrimitive.float }.toFloatArray(),
            scores = o.getValue("scores").jsonArray.map { it.jsonPrimitive.float }.toFloatArray(),
            maxScore = o.getValue("max_score").jsonPrimitive.float,
        )
    }

    /** WAV PCM16 mono → amostras int16 (procura o chunk `data`). */
    fun readPcm16(file: File): ShortArray {
        val b = ByteBuffer.wrap(file.readBytes()).order(ByteOrder.LITTLE_ENDIAN)
        var pos = 12
        while (pos + 8 <= b.limit()) {
            val id = String(ByteArray(4) { b.get(pos + it) })
            val size = b.getInt(pos + 4)
            if (id == "data") {
                val n = minOf(size, b.limit() - pos - 8) / 2
                return ShortArray(n) { b.getShort(pos + 8 + it * 2) }
            }
            pos += 8 + size + (size and 1)
        }
        error("WAV sem chunk data: $file")
    }

    fun pcm(clip: Clip): ShortArray = readPcm16(File(ASSETS, clip.name))

    fun floats(pcm: ShortArray): FloatArray = FloatArray(pcm.size) { pcm[it] / 32768f }
}
