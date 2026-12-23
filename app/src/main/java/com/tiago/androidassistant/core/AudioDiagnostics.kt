package com.tiago.androidassistant.core

import com.tiago.androidassistant.audio.stt.STT_SAMPLE_RATE
import java.util.Locale
import kotlin.math.abs
import kotlin.math.log10
import kotlin.math.max
import kotlin.math.sqrt

/**
 * Diagnóstico do áudio que chega à wake word em Listening (só builds debuggable): nível,
 * silêncio digital, atraso do consumo e score do openWakeWord, mais um anel com os últimos
 * segundos para analisar fora do aparelho (rodar o detector no WAV, calibrar limiar).
 */
interface AudioDiagnostics {
    /** Bloco entregue à wake word; [lagSamples] = áudio acumulado ainda não consumido. */
    fun onListeningAudio(samples: FloatArray, lagSamples: Long)

    /** Score do detector (openWakeWord: um a cada 80 ms, 0..1). Chamado na thread do detector. */
    fun onWakeScore(score: Float) = Unit

    fun onWake(keyword: String)

    object None : AudioDiagnostics {
        override fun onListeningAudio(samples: FloatArray, lagSamples: Long) = Unit
        override fun onWake(keyword: String) = Unit
    }
}

/**
 * Implementação pura: a cada [reportSamples] loga RMS/pico (dBFS), fração de blocos em
 * silêncio digital, o maior atraso e o maior score; cada pico de score acima de [nearMiss]
 * vira uma linha própria (`KWS diag: score=…`), para ver quase-acertos e falsos positivos.
 * A cada [dumpSamples] entrega o anel de [ringSamples] (mais antigo primeiro) a [dump]
 * (que grava o WAV fora desta thread).
 */
class LevelDiagnostics(
    private val log: (String) -> Unit,
    private val dump: ((FloatArray) -> Unit)? = null,
    private val reportSamples: Int = 5 * STT_SAMPLE_RATE,
    private val dumpSamples: Int = 30 * STT_SAMPLE_RATE,
    ringSamples: Int = 30 * STT_SAMPLE_RATE,
    private val nearMiss: Float = 0.1f,
) : AudioDiagnostics {

    private val ring = FloatArray(ringSamples)
    private var ringPos = 0
    private var ringFilled = 0

    private var sumSquares = 0.0
    private var peak = 0f
    private var count = 0
    private var chunks = 0
    private var silentChunks = 0
    private var maxLag = 0L
    private var sinceDump = 0
    private var wakes = 0
    private var maxScore = -1f

    /** Pico de score em curso (acima de [nearMiss]); logado quando o score volta a cair. */
    private var burstPeak = -1f
    private var burstScores = 0

    /** Amostras vistas desde o início (posição no áudio, para casar com o WAV). */
    private var totalSamples = 0L

    override fun onListeningAudio(samples: FloatArray, lagSamples: Long) {
        var chunkPeak = 0f
        for (s in samples) {
            val a = abs(s)
            sumSquares += (s * s).toDouble()
            if (a > chunkPeak) chunkPeak = a
            ring[ringPos] = s
            ringPos = (ringPos + 1) % ring.size
        }
        ringFilled = minOf(ring.size, ringFilled + samples.size)
        totalSamples += samples.size
        peak = max(peak, chunkPeak)
        count += samples.size
        chunks++
        if (chunkPeak < DIGITAL_SILENCE) silentChunks++
        maxLag = max(maxLag, lagSamples)
        if (count >= reportSamples) report()
        sinceDump += samples.size
        if (dump != null && sinceDump >= dumpSamples) {
            sinceDump = 0
            dump.invoke(snapshot())
        }
    }

    override fun onWakeScore(score: Float) {
        maxScore = max(maxScore, score)
        if (score >= nearMiss) {
            burstPeak = max(burstPeak, score)
            burstScores++
        } else if (burstPeak >= 0f) {
            log("KWS diag: score=${fmt(burstPeak)} (${burstScores * 80} ms acima de ${fmt(nearMiss)}) t=${seconds(totalSamples)} s")
            burstPeak = -1f
            burstScores = 0
        }
    }

    override fun onWake(keyword: String) {
        wakes++
        log("KWS diag: detecção $keyword t=${seconds(totalSamples)} s")
    }

    /** Anel do mais antigo ao mais novo. */
    fun snapshot(): FloatArray {
        val out = FloatArray(ringFilled)
        val start = (ringPos - ringFilled + ring.size) % ring.size
        for (i in 0 until ringFilled) out[i] = ring[(start + i) % ring.size]
        return out
    }

    private fun report() {
        val rms = sqrt(sumSquares / count).toFloat()
        val score = if (maxScore >= 0f) " scoreMax=${fmt(maxScore)}" else ""
        log(
            "KWS diag: rms=${dbfs(rms)} dBFS pico=${dbfs(peak)} dBFS silencioDigital=${silentChunks * 100 / chunks}% " +
                "atrasoMax=${maxLag * 1000 / STT_SAMPLE_RATE} ms blocos=$chunks deteccoes=$wakes$score",
        )
        sumSquares = 0.0
        peak = 0f
        count = 0
        chunks = 0
        silentChunks = 0
        maxLag = 0
        maxScore = -1f
    }

    companion object {
        /** Abaixo disso (≈ -90 dBFS) o bloco é zero/silêncio digital (mic silenciado). */
        const val DIGITAL_SILENCE = 3e-5f

        fun dbfs(x: Float): String = if (x <= 0f) "-inf" else String.format(Locale.ROOT, "%.1f", 20 * log10(x))

        private fun fmt(x: Float) = String.format(Locale.ROOT, "%.3f", x)

        private fun seconds(samples: Long) = String.format(Locale.ROOT, "%.1f", samples.toDouble() / STT_SAMPLE_RATE)
    }
}

/** WAV PCM16 mono 16 kHz (grava em `.tmp` e renomeia). */
fun writeWav16(file: java.io.File, samples: FloatArray, sampleRate: Int = STT_SAMPLE_RATE) {
    file.parentFile?.mkdirs()
    val data = java.nio.ByteBuffer.allocate(44 + samples.size * 2).order(java.nio.ByteOrder.LITTLE_ENDIAN)
    data.put("RIFF".toByteArray()).putInt(36 + samples.size * 2).put("WAVE".toByteArray())
    data.put("fmt ".toByteArray()).putInt(16).putShort(1).putShort(1).putInt(sampleRate).putInt(sampleRate * 2)
        .putShort(2).putShort(16)
    data.put("data".toByteArray()).putInt(samples.size * 2)
    for (s in samples) data.putShort((s.coerceIn(-1f, 1f) * 32767).toInt().toShort())
    val tmp = java.io.File(file.path + ".tmp")
    tmp.writeBytes(data.array())
    if (!tmp.renameTo(file)) tmp.delete()
}

/**
 * Ajustes de calibração da wake word lidos de `files/diag/wake.conf` (só build debuggable),
 * para calibrar no aparelho sem recompilar. Formato `chave=valor`, uma por linha:
 *
 * - `threshold=0.5`: limiar do openWakeWord (0..1); **não** grava áudio;
 * - `dump=1`: opt-in explícito para regravar `files/diag/kws_last.wav` (últimos 30 s);
 * - `collect=1`: opt-in explícito para, além do `kws_last.wav`, guardar cada janela de 30 s em
 *   `files/diag/collect/kws_<epochMs>.wav` (até [maxCollectFiles]; as mais antigas saem);
 * - `max_files=N`: teto de arquivos em `collect/` (1..1000; padrão 60).
 *
 * Sem `dump=1`/`collect=1`, nenhum WAV é gravado nem regravado (mesmo em build debug).
 * Relido a cada início de escuta e a cada janela de 30 s.
 */
data class WakeDiagConfig(
    val threshold: Float? = null,
    val dump: Boolean = false,
    val collect: Boolean = false,
    val maxCollectFiles: Int = 60,
) {
    /** Só grava áudio com opt-in explícito; `collect=1` também implica o dump rotativo. */
    val audioDumpEnabled: Boolean get() = dump || collect

    companion object {
        fun parse(text: String): WakeDiagConfig {
            val map = text.lineSequence()
                .map { it.substringBefore('#').trim() }
                .filter { '=' in it }
                .associate { it.substringBefore('=').trim() to it.substringAfter('=').trim() }
            fun flag(key: String) = map[key]?.let { it == "1" || it.equals("true", ignoreCase = true) } ?: false
            return WakeDiagConfig(
                threshold = map["threshold"]?.toFloatOrNull()?.takeIf { it in 0f..1f },
                dump = flag("dump"),
                collect = flag("collect"),
                maxCollectFiles = map["max_files"]?.toIntOrNull()?.coerceIn(1, 1000) ?: 60,
            )
        }
    }
}
