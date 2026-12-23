package com.tiago.androidassistant

import android.os.Bundle
import android.util.Log
import androidx.test.runner.AndroidJUnitRunner
import com.tiago.androidassistant.audio.stt.ModelStore
import com.tiago.androidassistant.audio.stt.SttModelCatalog
import com.tiago.androidassistant.audio.wake.KwsModelCatalog
import com.tiago.androidassistant.audio.wake.OwwModelCatalog
import java.io.File

/**
 * Runner dos testes instrumentados no CI: confere que o seed dos modelos (STT/VAD,
 * openWakeWord e KWS) foi aplicado em `filesDir/models` antes dos testes. Se faltar ou
 * divergir algum arquivo, falha explicitamente em vez de deixar os testes baixarem os
 * ~114 MB silenciosamente.
 */
class DeviceModelsAndroidJUnitRunner : AndroidJUnitRunner() {
    override fun onCreate(arguments: Bundle?) {
        super.onCreate(arguments)
        val modelsDir = ModelStore.modelsDir(targetContext)
        val expected = SttModelCatalog.DEFAULT.all +
            OwwModelCatalog.DEFAULT.all +
            KwsModelCatalog.DEFAULT.all
        val missing = expected.filter { model ->
            val file = File(modelsDir, model.relativePath)
            !file.isFile || file.length() != model.sizeBytes
        }
        check(missing.isEmpty()) {
            "Seed dos modelos não aplicado em ${modelsDir.absolutePath}; " +
                "faltando/divergente: ${missing.joinToString { it.relativePath }}"
        }
        Log.i("SttDevice", "Seed dos modelos OK: ${expected.size} arquivo(s) em ${modelsDir.absolutePath}")
    }
}
