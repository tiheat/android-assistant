package com.tiago.androidassistant.debug

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import com.tiago.androidassistant.ui.designsystem.LumeThemeId
import com.tiago.androidassistant.ui.preview.LumePreviewCatalog

/**
 * Só no debug: renderiza uma tela/estado do [LumePreviewCatalog] em tela cheia para capturar o
 * print (substitui o renderizador de preview do Android Studio quando ele não está disponível).
 *
 * `adb shell am start -n com.tiago.lume/com.tiago.androidassistant.debug.DesignPreviewActivity \
 *    --es screen listen --es theme mare --ez dark true`
 */
class DesignPreviewActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        val screen = intent.getStringExtra("screen") ?: "idle"
        val theme = LumeThemeId.fromKey(intent.getStringExtra("theme"))
        val dark = intent.getBooleanExtra("dark", false)
        setContent { LumePreviewCatalog.Render(screen, theme, dark) }
    }
}
