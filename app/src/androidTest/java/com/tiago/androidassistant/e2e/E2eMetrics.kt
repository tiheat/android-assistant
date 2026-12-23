package com.tiago.androidassistant.e2e

import android.os.Build
import android.os.Debug
import androidx.test.platform.app.InstrumentationRegistry
import org.json.JSONObject
import org.junit.Assert.assertTrue
import java.io.File

/**
 * Métricas de não-regressão dos e2e (latência por etapa e memória).
 *
 * Cada valor vai para o logcat (`E2E_METRIC nome=valor unidade`, fácil de extrair com
 * `adb logcat -s E2E | grep E2E_METRIC`) e para `files/e2e-artifacts/metrics.jsonl` (o CI publica).
 * [check] compara com o teto do perfil do aparelho em `assets/e2e/metrics-baseline.json`
 * (`emulator` ou `device`) vezes a tolerância (`-e metricsTolerance 1.5`, padrão 1.0). Os tetos são
 * folgados de propósito (emulador do CI é lento e varia): pegam regressão grosseira (ex.: Whisper
 * 3x mais lento, PSS dobrando), não ruído. `-e metricsStrict false` só registra.
 */
object E2eMetrics {
    private val args get() = InstrumentationRegistry.getArguments()
    private val tolerance: Double get() = args.getString("metricsTolerance")?.toDoubleOrNull() ?: 1.0
    private val strict: Boolean get() = args.getString("metricsStrict") != "false"

    private val baseline: JSONObject by lazy {
        val text = InstrumentationRegistry.getInstrumentation().context.assets
            .open("e2e/metrics-baseline.json").bufferedReader().use { it.readText() }
        JSONObject(text).getJSONObject(if (isEmulator) "emulator" else "device")
    }

    fun record(name: String, value: Long, unit: String, scenario: String) {
        e2eLog("E2E_METRIC $name=$value $unit scenario=$scenario api=${Build.VERSION.SDK_INT} model=${Build.MODEL}")
        runCatching {
            val dir = FailureArtifactsRule.artifactsDir().apply { mkdirs() }
            File(dir, "metrics.jsonl").appendText(
                JSONObject()
                    .put("name", name).put("value", value).put("unit", unit).put("scenario", scenario)
                    .put("api", Build.VERSION.SDK_INT).put("model", Build.MODEL).put("emulator", isEmulator)
                    .toString() + "\n",
            )
        }
    }

    /** Registra e confere o teto (se houver um para [name] no perfil). */
    fun check(name: String, value: Long, unit: String, scenario: String) {
        record(name, value, unit, scenario)
        if (!baseline.has(name)) return
        val ceiling = baseline.getLong(name) * tolerance
        if (strict) {
            assertTrue("$name=$value $unit passou do teto ${ceiling.toLong()} (baseline x $tolerance)", value <= ceiling)
        } else if (value > ceiling) {
            e2eLog("E2E_METRIC_OVER $name=$value teto=${ceiling.toLong()}")
        }
    }

    /** PSS total do processo do app (o teste roda no mesmo processo), em KB. */
    fun pssKb(): Long {
        val info = Debug.MemoryInfo()
        Debug.getMemoryInfo(info)
        return info.totalPss.toLong()
    }
}
