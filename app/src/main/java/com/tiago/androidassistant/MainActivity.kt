package com.tiago.androidassistant

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import com.tiago.androidassistant.ui.AppNavHost
import com.tiago.androidassistant.ui.theme.AndroidAssistantTheme
import com.tiago.androidassistant.voice.AppVisibility
import com.tiago.androidassistant.voice.LegacyAssistantCleanup

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        LegacyAssistantCleanup.run(this)
        enableEdgeToEdge()
        setContent {
            AndroidAssistantTheme {
                AppNavHost()
            }
        }
    }

    // Com a tela principal visível, a wake word não abre o painel por cima (a tela já mostra o estado).
    override fun onStart() {
        super.onStart()
        AppVisibility.onStart()
    }

    override fun onStop() {
        AppVisibility.onStop()
        super.onStop()
    }
}
