/*
 * Port em Kotlin, inteiro e bit a bit, do "micro_frontend" do TensorFlow Lite Micro
 * (tensorflow/lite/experimental/microfrontend/lib: window, fft, filterbank, noise_reduction,
 * pcan_gain_control, log_scale) e do kiss_fftr de ponto fixo de 16 bits (kissfft) que ele usa,
 * na configuração do pymicro-features 2.0.2 (a mesma do microWakeWord e do ESPHome):
 * https://github.com/tensorflow/tflite-micro/tree/main/tensorflow/lite/experimental/microfrontend
 * https://github.com/rhasspy/pymicro-features (python.cpp: janela 30 ms, passo 10 ms, 40 canais,
 * 125–7500 Hz, redução de ruído 10/0,025/0,06/0,05, PCAN 0,95/80/21, log com scale_shift 6)
 *
 * Copyright 2018 The TensorFlow Authors. Licenciado sob Apache License, Version 2.0.
 * kissfft: Copyright (c) 2003-2010, Mark Borgerding. Licença BSD-3-Clause.
 * Textos em app/src/main/assets/licenses/ (Apache-2.0.txt, kissfft-BSD-3-Clause.txt) e
 * THIRD_PARTY_NOTICES.md. Conferido contra o pymicro-features nos golden files de
 * app/src/androidTest/assets/wake (MicroFrontendTest).
 */
package com.tiago.androidassistant.audio.wake

/**
 * Features de áudio do microWakeWord: recebe PCM16 mono 16 kHz em blocos de [STEP] amostras
 * (10 ms) e devolve, a cada bloco depois dos primeiros [WINDOW] (30 ms), um vetor de
 * [CHANNELS] valores uint16 (escala do log do frontend; o modelo usa `valor × 0,0390625`).
 *
 * Não é thread-safe.
 */
class MicroFrontend {
    // ---- janela (Hann, 12 bits) ----
    private val coefficients = ShortArray(WINDOW) { i ->
        val arg = (Math.PI.toFloat() * 2.0f) / WINDOW.toFloat()
        val v = 0.5f - 0.5f * kotlin.math.cos(arg * (i + 0.5f))
        kotlin.math.floor(v * (1 shl WINDOW_BITS) + 0.5f).toInt().toShort()
    }
    private val input = ShortArray(WINDOW)
    private var inputUsed = 0
    private val windowed = ShortArray(WINDOW)
    private var maxAbs = 0

    // ---- FFT ----
    private val fft = KissFftr16(FFT_SIZE)
    private val fftInput = ShortArray(FFT_SIZE)
    private val fftRe = IntArray(FFT_SIZE / 2 + 1)
    private val fftIm = IntArray(FFT_SIZE / 2 + 1)
    private val energy = IntArray(FFT_SIZE / 2 + 1)

    // ---- filterbank ----
    private val fb = Filterbank(CHANNELS, 125.0f, 7500.0f, SAMPLE_RATE, FFT_SIZE / 2 + 1)
    private val work = LongArray(CHANNELS + 1) // uint64

    // ---- redução de ruído (uint32 em Long) ----
    private val estimate = LongArray(CHANNELS)
    private val evenSmoothing = (0.025 * (1 shl NR_BITS)).toInt() and 0xFFFF
    private val oddSmoothing = (0.06 * (1 shl NR_BITS)).toInt() and 0xFFFF
    private val minSignalRemaining = (0.05 * (1 shl NR_BITS)).toInt() and 0xFFFF

    // ---- PCAN ----
    private val inputCorrectionBits = msb32(FFT_SIZE.toLong()) - 1 - (FILTERBANK_BITS / 2)
    private val snrShift = PCAN_GAIN_BITS - inputCorrectionBits - PCAN_SNR_BITS
    private val gainLut = pcanLut(SMOOTHING_BITS - inputCorrectionBits)

    private val signal = LongArray(CHANNELS)

    /** Descarta todo o estado (janela, FFT, filterbank e estimativa de ruído), como `FrontendReset`. */
    fun reset() {
        input.fill(0)
        inputUsed = 0
        windowed.fill(0)
        maxAbs = 0
        fftInput.fill(0)
        fftRe.fill(0)
        fftIm.fill(0)
        work.fill(0)
        estimate.fill(0)
    }

    /**
     * Processa um bloco de [STEP] amostras de [samples] a partir de [offset] (como
     * `FrontendProcessSamples` com 160 amostras, que é como o pymicro-features e o ESPHome chamam:
     * a janela sempre tem espaço para o bloco inteiro). Devolve `true` e grava as [CHANNELS]
     * features em [out] quando a janela de 30 ms fica completa (a partir do 3º bloco, um por bloco).
     */
    fun processStep(samples: ShortArray, offset: Int, out: IntArray): Boolean {
        System.arraycopy(samples, offset, input, inputUsed, STEP)
        inputUsed += STEP
        if (inputUsed < WINDOW) return false

        var max = 0
        for (i in 0 until WINDOW) {
            val v = ((input[i].toInt() * coefficients[i].toInt()) shr WINDOW_BITS).toShort()
            windowed[i] = v
            var a = v
            if (a < 0) a = (-a).toShort()
            if (a > max) max = a.toInt()
        }
        System.arraycopy(input, STEP, input, 0, WINDOW - STEP)
        inputUsed -= STEP
        maxAbs = max

        computeFeatures(out)
        return true
    }

    private fun computeFeatures(out: IntArray) {
        val inputShift = 15 - msb32(maxAbs.toLong())
        // FftCompute
        for (i in 0 until WINDOW) {
            fftInput[i] = ((windowed[i].toInt() and 0xFFFF) shl inputShift).toShort()
        }
        for (i in WINDOW until FFT_SIZE) fftInput[i] = 0
        fft.forward(fftInput, fftRe, fftIm)

        // FilterbankConvertFftComplexToEnergy (int32 com wrap, como no C)
        for (i in fb.startIndex until fb.endIndex) {
            val re = fftRe[i]
            val im = fftIm[i]
            energy[i] = re * re + im * im
        }
        // FilterbankAccumulateChannels. Fora de [start, end) o C lê o buffer reaproveitado da FFT,
        // mas sempre com peso zero; aqui o valor é 0 (mesmo resultado).
        var weightAcc = 0L
        var unweightAcc = 0L
        for (c in 0..CHANNELS) {
            val fStart = fb.channelFrequencyStarts[c]
            val wStart = fb.channelWeightStarts[c]
            val width = fb.channelWidths[c]
            for (j in 0 until width) {
                val idx = fStart + j
                val m = if (idx >= fb.startIndex && idx < fb.endIndex) energy[idx].toLong() else 0L
                // (uint64_t)int32 estende o sinal; o produto é módulo 2^64 (Long faz o mesmo).
                weightAcc += fb.weights[wStart + j].toLong() * m
                unweightAcc += fb.unweights[wStart + j].toLong() * m
            }
            work[c] = weightAcc
            weightAcc = unweightAcc
            unweightAcc = 0
        }
        // FilterbankSqrt
        for (c in 0 until CHANNELS) {
            signal[c] = (sqrt64(work[c + 1]) ushr inputShift) and U32
        }
        // NoiseReductionApply
        for (c in 0 until CHANNELS) {
            val smoothing = (if (c and 1 == 0) evenSmoothing else oddSmoothing).toLong()
            val oneMinus = (1L shl NR_BITS) - smoothing
            val scaledUp = (signal[c] shl SMOOTHING_BITS) and U32
            var est = ((scaledUp * smoothing + estimate[c] * oneMinus) ushr NR_BITS) and U32
            estimate[c] = est
            if (est > scaledUp) est = scaledUp
            val floor = ((signal[c] * minSignalRemaining) ushr NR_BITS) and U32
            val subtracted = (scaledUp - est) ushr SMOOTHING_BITS
            signal[c] = if (subtracted > floor) subtracted else floor
        }
        // PcanGainControlApply
        for (c in 0 until CHANNELS) {
            val gain = wideDynamicFunction(estimate[c], gainLut).toLong() and U32
            val snr = (mulU64(signal[c], gain) ushr snrShift) and U32
            signal[c] = pcanShrink(snr)
        }
        // LogScaleApply
        val correctionBits = msb32(FFT_SIZE.toLong()) - 1 - (FILTERBANK_BITS / 2)
        for (c in 0 until CHANNELS) {
            var value = signal[c]
            value = if (correctionBits < 0) value ushr -correctionBits else (value shl correctionBits) and U32
            value = if (value > 1) log(value, LOG_SCALE_SHIFT) else 0
            out[c] = if (value < 0xFFFF) value.toInt() else 0xFFFF
        }
    }

    companion object {
        const val SAMPLE_RATE = 16_000
        const val WINDOW = 480 // 30 ms
        const val STEP = 160 // 10 ms
        const val CHANNELS = 40
        const val FFT_SIZE = 512

        /** Escala das features para o float que o modelo espera (pymicro-features `FLOAT32_SCALE`). */
        const val FLOAT32_SCALE = 0.0390625f

        private const val WINDOW_BITS = 12
        private const val FILTERBANK_BITS = 12
        private const val NR_BITS = 14
        private const val SMOOTHING_BITS = 10
        private const val PCAN_SNR_BITS = 12
        private const val PCAN_OUTPUT_BITS = 6
        private const val PCAN_GAIN_BITS = 21
        private const val PCAN_STRENGTH = 0.95f
        private const val PCAN_OFFSET = 80.0f
        private const val WDF_BITS = 32
        private const val WDF_LUT_SIZE = 4 * WDF_BITS - 3
        private const val LOG_SCALE_SHIFT = 6
        private const val LOG_SCALE_LOG2 = 16
        private const val LOG_SEGMENTS_LOG2 = 7
        private const val LOG_SCALE = 65536L
        private const val LOG_COEFF = 45426L
        private const val U32 = 0xFFFF_FFFFL

        private val LOG_LUT = intArrayOf(
            0, 224, 442, 654, 861, 1063, 1259, 1450, 1636, 1817, 1992, 2163,
            2329, 2490, 2646, 2797, 2944, 3087, 3224, 3358, 3487, 3611, 3732, 3848,
            3960, 4068, 4172, 4272, 4368, 4460, 4549, 4633, 4714, 4791, 4864, 4934,
            5001, 5063, 5123, 5178, 5231, 5280, 5326, 5368, 5408, 5444, 5477, 5507,
            5533, 5557, 5578, 5595, 5610, 5622, 5631, 5637, 5640, 5641, 5638, 5633,
            5626, 5615, 5602, 5586, 5568, 5547, 5524, 5498, 5470, 5439, 5406, 5370,
            5332, 5291, 5249, 5203, 5156, 5106, 5054, 5000, 4944, 4885, 4825, 4762,
            4697, 4630, 4561, 4490, 4416, 4341, 4264, 4184, 4103, 4020, 3935, 3848,
            3759, 3668, 3575, 3481, 3384, 3286, 3186, 3084, 2981, 2875, 2768, 2659,
            2549, 2437, 2323, 2207, 2090, 1971, 1851, 1729, 1605, 1480, 1353, 1224,
            1094, 963, 830, 695, 559, 421, 282, 142, 0, 0,
        )

        /** `MostSignificantBit32` (0 para 0). */
        internal fun msb32(n: Long): Int = if (n == 0L) 0 else 32 - Integer.numberOfLeadingZeros(n.toInt())

        private fun msb64(n: Long): Int = if (n == 0L) 0 else 64 - java.lang.Long.numberOfLeadingZeros(n)

        /** Produto uint32 × uint32 → uint64 (cabe em 64 bits sem sinal; Long guarda os bits). */
        private fun mulU64(a: Long, b: Long): Long = a * b

        private fun sqrt32(numIn: Long): Long {
            var num = numIn
            if (num == 0L) return 0
            var res = 0L
            var maxBit = 32 - msb32(num)
            maxBit = maxBit or 1
            var bit = 1L shl (31 - maxBit)
            var iterations = (31 - maxBit) / 2 + 1
            while (iterations-- > 0) {
                if (num >= res + bit) {
                    num -= res + bit
                    res = (res ushr 1) + bit
                } else {
                    res = res ushr 1
                }
                bit = bit ushr 2
            }
            if (num > res && res != 0xFFFFL) ++res
            return res and 0xFFFF // uint16_t
        }

        private fun sqrt64(numIn: Long): Long {
            if ((numIn ushr 32) == 0L) return sqrt32(numIn)
            var num = numIn.toULong()
            var res = 0UL
            var maxBit = 64 - msb64(numIn)
            maxBit = maxBit or 1
            var bit = 1UL shl (63 - maxBit)
            var iterations = (63 - maxBit) / 2 + 1
            while (iterations-- > 0) {
                if (num >= res + bit) {
                    num -= res + bit
                    res = (res shr 1) + bit
                } else {
                    res = res shr 1
                }
                bit = bit shr 2
            }
            if (num > res && res != 0xFFFFFFFFUL) ++res
            return res.toLong() and U32 // uint32_t
        }

        private fun pcanGainLookup(inputBits: Int, x: Long): Short {
            val xf = x.toFloat() / (1L shl inputBits).toFloat()
            val gain = (1L shl PCAN_GAIN_BITS).toFloat() *
                Math.pow((xf + PCAN_OFFSET).toDouble(), (-PCAN_STRENGTH).toDouble()).toFloat()
            if (gain > 0x7FFF) return 0x7FFF
            return (gain + 0.5f).toInt().toShort()
        }

        /** LUT do `PcanGainControlPopulateState`, já com o deslocamento de −6 desfeito (índice direto). */
        private fun pcanLut(inputBits: Int): ShortArray {
            val lut = ShortArray(WDF_LUT_SIZE)
            lut[0] = pcanGainLookup(inputBits, 0)
            lut[1] = pcanGainLookup(inputBits, 1)
            for (interval in 2..WDF_BITS) {
                val x0 = 1L shl (interval - 1)
                val x1 = x0 + (x0 shr 1)
                val x2 = if (interval == WDF_BITS) x0 + (x0 - 1) else 2 * x0
                val y0 = pcanGainLookup(inputBits, x0)
                val y1 = pcanGainLookup(inputBits, x1)
                val y2 = pcanGainLookup(inputBits, x2)
                val diff1 = y1 - y0
                val diff2 = y2 - y0
                val a1 = 4 * diff1 - diff2
                val a2 = diff2 - a1
                val base = 4 * interval - 6
                lut[base] = y0
                lut[base + 1] = a1.toShort()
                lut[base + 2] = a2.toShort()
            }
            return lut
        }

        private fun wideDynamicFunction(x: Long, lut: ShortArray): Short {
            if (x <= 2) return lut[x.toInt()]
            val interval = msb32(x)
            val base = 4 * interval - 6
            val shifted = if (interval < 11) (x shl (11 - interval)) else (x ushr (interval - 11))
            val frac = (shifted and 0x3FF).toInt()
            var result = (lut[base + 2].toInt() * frac) shr 5
            result += (lut[base + 1].toInt() shl 5)
            result *= frac
            result = (result + (1 shl 14)) shr 15
            result += lut[base].toInt()
            return result.toShort()
        }

        private fun pcanShrink(x: Long): Long =
            if (x < (2L shl PCAN_SNR_BITS)) {
                ((x * x) ushr (2 + 2 * PCAN_SNR_BITS - PCAN_OUTPUT_BITS)) and U32
            } else {
                ((x ushr (PCAN_SNR_BITS - PCAN_OUTPUT_BITS)) - (1L shl PCAN_OUTPUT_BITS)) and U32
            }

        private fun log2FractionPart(x: Long, log2x: Int): Long {
            var frac = (x - (1L shl log2x)).toInt() // int32_t
            frac = if (log2x < LOG_SCALE_LOG2) frac shl (LOG_SCALE_LOG2 - log2x) else frac shr (log2x - LOG_SCALE_LOG2)
            val baseSeg = (frac.toLong() and U32) ushr (LOG_SCALE_LOG2 - LOG_SEGMENTS_LOG2)
            val segUnit = (1L shl LOG_SCALE_LOG2) ushr LOG_SEGMENTS_LOG2
            val c0 = LOG_LUT[baseSeg.toInt()]
            val c1 = LOG_LUT[baseSeg.toInt() + 1]
            val segBase = (segUnit * baseSeg).toInt()
            val relPos = ((c1 - c0) * (frac - segBase)) shr LOG_SCALE_LOG2
            return (frac + c0 + relPos).toLong() and U32
        }

        private fun log(x: Long, scaleShift: Int): Long {
            val integer = msb32(x) - 1
            val fraction = log2FractionPart(x, integer)
            val log2 = ((integer.toLong() shl LOG_SCALE_LOG2) + fraction) and U32
            val round = LOG_SCALE / 2
            val loge = ((LOG_COEFF * log2 + round) ushr LOG_SCALE_LOG2) and U32
            return (((loge shl scaleShift) and U32) + round and U32) ushr LOG_SCALE_LOG2
        }
    }
}

/** Pesos do filterbank mel (`FilterbankPopulateState`), com o mesmo alinhamento/padding do C. */
internal class Filterbank(numChannels: Int, lower: Float, upper: Float, sampleRate: Int, spectrumSize: Int) {
    val channelFrequencyStarts = IntArray(numChannels + 1)
    val channelWeightStarts = IntArray(numChannels + 1)
    val channelWidths = IntArray(numChannels + 1)
    val weights: ShortArray
    val unweights: ShortArray
    val startIndex: Int
    var endIndex: Int = 0
        private set

    init {
        val n1 = numChannels + 1
        val indexAlignment = 2 // kFilterbankIndexAlignment (4) / sizeof(int16_t)
        val blockSize = 4
        val centerMel = FloatArray(n1)
        val melLow = freqToMel(lower)
        val melHi = freqToMel(upper)
        val melSpacing = (melHi - melLow) / n1.toFloat()
        for (i in 0 until n1) centerMel[i] = melLow + melSpacing * (i + 1)
        val hzPerSbin = 0.5f * sampleRate / (spectrumSize.toFloat() - 1)
        startIndex = (1.5f + lower / hzPerSbin).toInt()
        val actualStarts = IntArray(n1)
        val actualWidths = IntArray(n1)
        var chanFreqIndexStart = startIndex
        var weightIndexStart = 0
        var needsZeros = false
        for (chan in 0 until n1) {
            var freqIndex = chanFreqIndexStart
            while (freqToMel(freqIndex * hzPerSbin) <= centerMel[chan]) ++freqIndex
            val width = freqIndex - chanFreqIndexStart
            actualStarts[chan] = chanFreqIndexStart
            actualWidths[chan] = width
            if (width == 0) {
                channelFrequencyStarts[chan] = 0
                channelWeightStarts[chan] = 0
                channelWidths[chan] = blockSize
                if (!needsZeros) {
                    needsZeros = true
                    for (j in 0 until chan) channelWeightStarts[j] += blockSize
                    weightIndexStart += blockSize
                }
            } else {
                val alignedStart = (chanFreqIndexStart / indexAlignment) * indexAlignment
                val alignedWidth = chanFreqIndexStart - alignedStart + width
                val paddedWidth = ((alignedWidth - 1) / blockSize + 1) * blockSize
                channelFrequencyStarts[chan] = alignedStart
                channelWeightStarts[chan] = weightIndexStart
                channelWidths[chan] = paddedWidth
                weightIndexStart += paddedWidth
            }
            chanFreqIndexStart = freqIndex
        }
        weights = ShortArray(weightIndexStart)
        unweights = ShortArray(weightIndexStart)
        for (chan in 0 until n1) {
            var frequency = actualStarts[chan]
            val numFrequencies = actualWidths[chan]
            val frequencyOffset = frequency - channelFrequencyStarts[chan]
            val weightStart = channelWeightStarts[chan]
            val denom = if (chan == 0) melLow else centerMel[chan - 1]
            for (j in 0 until numFrequencies) {
                val w = (centerMel[chan] - freqToMel(frequency * hzPerSbin)) / (centerMel[chan] - denom)
                val idx = weightStart + frequencyOffset + j
                weights[idx] = kotlin.math.floor(w * (1 shl 12) + 0.5f).toInt().toShort()
                unweights[idx] = kotlin.math.floor((1.0f - w) * (1 shl 12) + 0.5f).toInt().toShort()
                ++frequency
            }
            if (frequency > endIndex) endIndex = frequency
        }
        check(endIndex < spectrumSize) { "Filterbank end_index acima do espectro" }
    }

    private fun freqToMel(freq: Float): Float = 1127.0f * kotlin.math.ln1p((freq / 700.0f).toDouble()).toFloat()
}

/**
 * `kiss_fftr` real de ponto fixo de 16 bits (FIXED_POINT=16), para `nfft` = 2 × 4^k
 * (512 → FFT complexa de 256 = 4·4·4·4, só borboletas de raio 4). Aritmética int16 com o
 * arredondamento (`sround`) e o escalonamento (`C_FIXDIV`) do kissfft; resultados guardados
 * com truncamento para int16, como o C.
 */
internal class KissFftr16(nfft: Int) {
    private val ncfft = nfft / 2
    private val twRe = IntArray(ncfft)
    private val twIm = IntArray(ncfft)
    private val superRe = IntArray(ncfft / 2)
    private val superIm = IntArray(ncfft / 2)
    private val factors: IntArray
    private val bufRe = IntArray(ncfft)
    private val bufIm = IntArray(ncfft)

    init {
        require(nfft % 2 == 0)
        for (i in 0 until ncfft) {
            val phase = -2 * PI * i / ncfft
            twRe[i] = cosFixed(phase)
            twIm[i] = sinFixed(phase)
        }
        for (i in 0 until ncfft / 2) {
            val phase = -3.14159265358979323846264338327 * ((i + 1).toDouble() / ncfft + .5)
            superRe[i] = cosFixed(phase)
            superIm[i] = sinFixed(phase)
        }
        factors = factor(ncfft)
    }

    /** [input] tem `nfft` amostras; [outRe]/[outIm] recebem `nfft/2 + 1` bins. */
    fun forward(input: ShortArray, outRe: IntArray, outIm: IntArray) {
        // kiss_fft do sinal real empacotado como complexo (pares → re, ímpares → im).
        work(0, input, 0, 1, 0)
        val tdcR = fixdiv(bufRe[0], 2)
        val tdcI = fixdiv(bufIm[0], 2)
        outRe[0] = s16(tdcR + tdcI)
        outRe[ncfft] = s16(tdcR - tdcI)
        outIm[0] = 0
        outIm[ncfft] = 0
        for (k in 1..ncfft / 2) {
            val fpkR = fixdiv(bufRe[k], 2)
            val fpkI = fixdiv(bufIm[k], 2)
            val fpnkR = fixdiv(bufRe[ncfft - k], 2)
            val fpnkI = fixdiv(s16(-bufIm[ncfft - k]), 2)
            val f1kR = s16(fpkR + fpnkR)
            val f1kI = s16(fpkI + fpnkI)
            val f2kR = s16(fpkR - fpnkR)
            val f2kI = s16(fpkI - fpnkI)
            val twR = sround(f2kR * superRe[k - 1] - f2kI * superIm[k - 1])
            val twI = sround(f2kR * superIm[k - 1] + f2kI * superRe[k - 1])
            outRe[k] = s16((f1kR + twR) shr 1)
            outIm[k] = s16((f1kI + twI) shr 1)
            outRe[ncfft - k] = s16((f1kR - twR) shr 1)
            outIm[ncfft - k] = s16((twI - f1kI) shr 1)
        }
    }

    /** `kf_work` recursivo; [f] é o índice do complexo de entrada (cada um = 2 int16). */
    private fun work(out: Int, input: ShortArray, f0: Int, fstride: Int, factorIdx: Int) {
        val p = factors[factorIdx]
        val m = factors[factorIdx + 1]
        var f = f0
        if (m == 1) {
            for (k in 0 until p) {
                bufRe[out + k] = input[2 * f].toInt()
                bufIm[out + k] = input[2 * f + 1].toInt()
                f += fstride
            }
        } else {
            for (k in 0 until p) {
                work(out + k * m, input, f, fstride * p, factorIdx + 2)
                f += fstride
            }
        }
        when (p) {
            4 -> bfly4(out, fstride, m)
            2 -> bfly2(out, fstride, m)
            else -> error("raio $p não suportado")
        }
    }

    private fun bfly2(out: Int, fstride: Int, m: Int) {
        var tw = 0
        for (k in 0 until m) {
            val a = out + k
            val b = a + m
            bufRe[a] = fixdiv(bufRe[a], 2); bufIm[a] = fixdiv(bufIm[a], 2)
            bufRe[b] = fixdiv(bufRe[b], 2); bufIm[b] = fixdiv(bufIm[b], 2)
            val tR = sround(bufRe[b] * twRe[tw] - bufIm[b] * twIm[tw])
            val tI = sround(bufRe[b] * twIm[tw] + bufIm[b] * twRe[tw])
            tw += fstride
            bufRe[b] = s16(bufRe[a] - tR); bufIm[b] = s16(bufIm[a] - tI)
            bufRe[a] = s16(bufRe[a] + tR); bufIm[a] = s16(bufIm[a] + tI)
        }
    }

    private fun bfly4(out: Int, fstride: Int, m: Int) {
        var tw1 = 0
        var tw2 = 0
        var tw3 = 0
        val m2 = 2 * m
        val m3 = 3 * m
        for (k in 0 until m) {
            val i0 = out + k
            val i1 = i0 + m
            val i2 = i0 + m2
            val i3 = i0 + m3
            for (i in intArrayOf(i0, i1, i2, i3)) {
                bufRe[i] = fixdiv(bufRe[i], 4); bufIm[i] = fixdiv(bufIm[i], 4)
            }
            val s0R = sround(bufRe[i1] * twRe[tw1] - bufIm[i1] * twIm[tw1])
            val s0I = sround(bufRe[i1] * twIm[tw1] + bufIm[i1] * twRe[tw1])
            val s1R = sround(bufRe[i2] * twRe[tw2] - bufIm[i2] * twIm[tw2])
            val s1I = sround(bufRe[i2] * twIm[tw2] + bufIm[i2] * twRe[tw2])
            val s2R = sround(bufRe[i3] * twRe[tw3] - bufIm[i3] * twIm[tw3])
            val s2I = sround(bufRe[i3] * twIm[tw3] + bufIm[i3] * twRe[tw3])
            val s5R = s16(bufRe[i0] - s1R)
            val s5I = s16(bufIm[i0] - s1I)
            bufRe[i0] = s16(bufRe[i0] + s1R); bufIm[i0] = s16(bufIm[i0] + s1I)
            val s3R = s16(s0R + s2R)
            val s3I = s16(s0I + s2I)
            val s4R = s16(s0R - s2R)
            val s4I = s16(s0I - s2I)
            bufRe[i2] = s16(bufRe[i0] - s3R); bufIm[i2] = s16(bufIm[i0] - s3I)
            tw1 += fstride
            tw2 += fstride * 2
            tw3 += fstride * 3
            bufRe[i0] = s16(bufRe[i0] + s3R); bufIm[i0] = s16(bufIm[i0] + s3I)
            // forward (inverse = 0)
            bufRe[i1] = s16(s5R + s4I); bufIm[i1] = s16(s5I - s4R)
            bufRe[i3] = s16(s5R - s4I); bufIm[i3] = s16(s5I + s4R)
        }
    }

    private companion object {
        const val PI = 3.141592653589793238462643383279502884197169399375105820974944
        const val FRACBITS = 15
        const val SAMP_MAX = 32767

        fun s16(v: Int): Int = v.toShort().toInt()

        fun sround(x: Int): Int = s16((x + (1 shl (FRACBITS - 1))) shr FRACBITS)

        fun fixdiv(x: Int, div: Int): Int = sround(x * (SAMP_MAX / div))

        fun cosFixed(phase: Double): Int = s16(kotlin.math.floor(.5 + SAMP_MAX * kotlin.math.cos(phase)).toInt())

        fun sinFixed(phase: Double): Int = s16(kotlin.math.floor(.5 + SAMP_MAX * kotlin.math.sin(phase)).toInt())

        fun factor(nIn: Int): IntArray {
            var n = nIn
            val out = mutableListOf<Int>()
            var p = 4
            val floorSqrt = kotlin.math.floor(kotlin.math.sqrt(n.toDouble()))
            do {
                while (n % p != 0) {
                    p = when (p) {
                        4 -> 2
                        2 -> 3
                        else -> p + 2
                    }
                    if (p > floorSqrt) p = n
                }
                n /= p
                out += p
                out += n
            } while (n > 1)
            return out.toIntArray()
        }
    }
}
