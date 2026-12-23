package com.tiago.androidassistant.audio

import com.tiago.androidassistant.e2e.Full
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.tiago.androidassistant.audio.stt.DEFAULT_WHISPER_THREADS
import com.tiago.androidassistant.audio.stt.ModelStore
import com.tiago.androidassistant.audio.stt.STT_SAMPLE_RATE
import com.tiago.androidassistant.audio.stt.SherpaWhisperRecognizer
import com.tiago.androidassistant.audio.stt.SttModelPaths
import com.tiago.androidassistant.audio.vad.SherpaSileroVadEngine
import com.tiago.androidassistant.audio.vad.VadEvent
import com.tiago.androidassistant.audio.vad.VoiceActivityDetector
import kotlinx.coroutines.runBlocking
import org.junit.AfterClass
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.BeforeClass
import org.junit.Test
import org.junit.runner.RunWith
import java.text.Normalizer

/**
 * Inferência nativa real: carga das libs do AAR, Whisper tiny pt-BR e Silero VAD.
 * Áudio: WAVs sintetizados pelo `gpt-4o-mini-tts` da OpenAI (PCM16 mono 16 kHz; ver THIRD_PARTY_NOTICES.md).
 * Resultados no logcat: `adb logcat -s SttDevice`.
 */
@Full
@RunWith(AndroidJUnit4::class)
class SttInferenceDeviceTest {

    companion object {
        private lateinit var paths: SttModelPaths
        private lateinit var recognizer: SherpaWhisperRecognizer

        /** `-e threads N` (padrão: o do app, DEFAULT_WHISPER_THREADS). */
        private val threads: Int
            get() = InstrumentationRegistry.getArguments().getString("threads")?.toIntOrNull() ?: DEFAULT_WHISPER_THREADS

        @JvmStatic
        @BeforeClass
        fun setUp() = runBlocking {
            paths = ModelStore.create(targetContext).ensureReady()
            val before = memSnapshot()
            log("mem antes do Whisper: $before")
            recognizer = timed("SherpaWhisperRecognizer init (load .so + modelos)") {
                SherpaWhisperRecognizer(paths.whisper, numThreads = threads)
            }.first
            log("Whisper numThreads=$threads")
            val after = memSnapshot()
            log("mem depois do Whisper: $after (Δ PSS ${(after.pssKb - before.pssKb) / 1024} MB)")
        }

        @JvmStatic
        @AfterClass
        fun tearDown() {
            if (::recognizer.isInitialized) recognizer.close()
            log("mem final: ${memSnapshot()}")
        }

        private val FRASES = mapOf(
            "stt/frase1.wav" to "Qual vai ser a previsão do tempo amanhã em São Paulo?",
            "stt/frase2.wav" to "Liga a luz da sala e coloca uma música tranquila.", // voz echo
            "stt/frase3.wav" to "Liga a luz da sala e coloca uma música tranquila.", // voz shimmer
        )
    }

    private fun norm(s: String) = Normalizer.normalize(s.lowercase(), Normalizer.Form.NFD)
        .replace(Regex("\\p{M}"), "").replace(Regex("[^a-z ]"), " ").split(" ").filter { it.length > 2 }

    /** Fração das palavras (>2 letras) da referência que aparecem na hipótese. */
    private fun wordRecall(ref: String, hyp: String): Double {
        val r = norm(ref)
        val h = norm(hyp).toSet()
        return r.count { it in h }.toDouble() / r.size
    }

    private suspend fun transcribeTimed(label: String, samples: FloatArray): String {
        val audioSec = samples.size.toDouble() / STT_SAMPLE_RATE
        val (text, ms) = timed("decode $label (${"%.2f".format(audioSec)} s áudio)") {
            recognizer.transcribe(samples)
        }
        log("RTF $label: ${"%.2f".format(ms / 1000.0 / audioSec)} | texto: \"$text\"")
        return text
    }

    @Test
    fun whisperTranscreveFrasesPtBr() = runBlocking {
        // Aquecimento (1ª inferência inclui alocações do ORT).
        transcribeTimed("warmup frase1", readWavAsset("stt/frase1.wav"))
        val recalls = FRASES.map { (asset, ref) ->
            val text = transcribeTimed(asset, readWavAsset(asset))
            val recall = wordRecall(ref, text)
            log("recall palavras $asset: ${"%.0f".format(recall * 100)}% (ref: \"$ref\")")
            assertTrue("transcrição vazia em $asset", text.isNotBlank())
            recall
        }
        log("mem após decodes: ${memSnapshot()}")
        // Whisper tiny é fraco em pt: exige plausibilidade na média, não frase a frase.
        assertTrue("recall médio baixo: $recalls", recalls.average() >= 0.5)
    }

    @Test
    fun whisperEmSilencioERuido() = runBlocking {
        // Só registra (alucinação é esperada no Whisper); não falha o teste.
        transcribeTimed("silêncio 3 s", silence(3f))
        transcribeTimed("ruído baixo 3 s", lowNoise(3f))
        Unit
    }

    private fun runVad(audio: FloatArray, chunk: Int = 1600): List<Pair<Long, VadEvent>> {
        val events = mutableListOf<Pair<Long, VadEvent>>()
        SherpaSileroVadEngine(paths.sileroVad).use { engine ->
            val vad = VoiceActivityDetector(engine)
            var pos = 0
            var maxMs = 0L
            val t0 = System.nanoTime()
            while (pos < audio.size) {
                val end = minOf(pos + chunk, audio.size)
                val c0 = System.nanoTime()
                vad.accept(audio.copyOfRange(pos, end)).forEach { events += pos.toLong() to it }
                maxMs = maxOf(maxMs, (System.nanoTime() - c0) / 1_000_000)
                pos = end
            }
            vad.flush().forEach { events += audio.size.toLong() to it }
            val totalMs = (System.nanoTime() - t0) / 1_000_000
            log("VAD: ${audio.size / STT_SAMPLE_RATE.toFloat()} s de áudio em $totalMs ms (pior chunk de ${chunk / 16} ms: $maxMs ms)")
        }
        events.forEach { (at, e) ->
            val t = "%.2f".format(at.toFloat() / STT_SAMPLE_RATE)
            when (e) {
                VadEvent.SpeechStarted -> log("VAD @${t}s SpeechStarted")
                is VadEvent.SpeechEnded -> log(
                    "VAD @${t}s SpeechEnded início=${"%.2f".format(e.startSample.toFloat() / STT_SAMPLE_RATE)}s " +
                        "duração=${"%.2f".format(e.durationSec)}s",
                )
            }
        }
        return events
    }

    @Test
    fun vadQuietoEmSilencioERuido() {
        val events = runVad(concat(silence(3f), lowNoise(4f)))
        assertTrue("VAD disparou em silêncio: $events", events.isEmpty())
    }

    @Test
    fun vadSegmentaDuasFrasesETranscreve() = runBlocking {
        val f1 = readWavAsset("stt/frase1.wav")
        val f2 = readWavAsset("stt/frase2.wav")
        val audio = concat(lowNoise(1f), f1, lowNoise(1.5f, seed = 1), f2, lowNoise(1f, seed = 2))
        val events = runVad(audio)

        // O TTS sintético pode ter pausas internas que o VAD corta em mais de um segmento; o que
        // importa é separar as duas frases (1,5 s de ruído entre elas) e transcrever cada uma.
        val starts = events.count { it.second == VadEvent.SpeechStarted }
        val ends = events.map { it.second }.filterIsInstance<VadEvent.SpeechEnded>()
        assertEquals("inícios e fins devem casar: $events", starts, ends.size)
        val startOffsets = events.filter { it.second == VadEvent.SpeechStarted }.map { it.first }
        val endOffsets = events.filter { it.second is VadEvent.SpeechEnded }.map { it.first }
        val groups = mutableListOf<MutableList<VadEvent.SpeechEnded>>()
        ends.forEachIndexed { i, seg ->
            if (i == 0 || startOffsets[i] - endOffsets[i - 1] > 16_000) groups += mutableListOf(seg) else groups.last() += seg
        }
        assertEquals("esperava 2 frases separadas: $events", 2, groups.size)
        for ((i, pair) in FRASES.values.zip(groups).withIndex()) {
            val (ref, segs) = pair
            val text = segs.map { transcribeTimed("utterance VAD ${i + 1}", it.utterance) }.joinToString(" ")
            log("recall utterance ${i + 1}: ${"%.0f".format(wordRecall(ref, text) * 100)}%")
        }
    }
}
