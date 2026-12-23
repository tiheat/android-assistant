package com.tiago.androidassistant

import android.os.Bundle
import android.util.Log
import androidx.test.runner.AndroidJUnitRunner
import com.tiago.androidassistant.audio.stt.ModelStore
import java.io.File

/**
 * Runner dos testes instrumentados: se o CI semeou os modelos em
 * `Android/data/<pkg>/files/device-models` (cache de ~108 MB), copia os arquivos que faltam
 * para `filesDir/models` antes dos testes. Sem a pasta, o comportamento é o do runner padrão
 * e os testes baixam os modelos sob demanda.
 */
class DeviceModelsAndroidJUnitRunner : AndroidJUnitRunner() {
    override fun onCreate(arguments: Bundle?) {
        super.onCreate(arguments)
        val context = targetContext
        val source = context.getExternalFilesDir(SEED_DIR) ?: return
        if (!source.isDirectory) return
        val dest = ModelStore.modelsDir(context)
        var copied = 0
        source.walkTopDown().filter { it.isFile }.forEach { file ->
            val target = File(dest, file.relativeTo(source).path)
            if (!target.isFile || target.length() != file.length()) {
                target.parentFile?.mkdirs()
                file.copyTo(target, overwrite = true)
                copied++
            }
        }
        if (copied > 0) Log.i("SttDevice", "Modelos semeados do cache: $copied arquivo(s)")
    }

    private companion object {
        const val SEED_DIR = "device-models"
    }
}
