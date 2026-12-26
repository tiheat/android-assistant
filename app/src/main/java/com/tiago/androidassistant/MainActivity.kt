package com.tiago.androidassistant

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.core.splashscreen.SplashScreen.Companion.installSplashScreen
import com.tiago.androidassistant.service.AppOpenListening
import com.tiago.androidassistant.ui.AppNavHost
import com.tiago.androidassistant.ui.AppThemeHost
import com.tiago.androidassistant.ui.designsystem.LumeAppEnter
import com.tiago.androidassistant.voice.AppVisibility
import com.tiago.androidassistant.voice.LegacyAssistantCleanup

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        // Splash do Lume (ADR 0021): troca Theme.Lume.Splash por Theme.Lume antes do super.onCreate.
        installSplashScreen()
        super.onCreate(savedInstanceState)
        LegacyAssistantCleanup.run(this)
        enableEdgeToEdge()
        // Vindo do "Abrir"/swipe up do painel: entrada animada do Lume (fade + slide).
        val fromPanel = savedInstanceState == null && intent.getBooleanExtra(EXTRA_FROM_PANEL, false)
        setContent {
            AppThemeHost(AppContainer.get(this).settingsRepository.appearance, systemBars = true) {
                LumeAppEnter(enabled = fromPanel) {
                    AppNavHost()
                }
            }
        }
    }

    // Com a tela principal visível, a wake word não abre o painel por cima (a tela já mostra o estado).
    override fun onStart() {
        super.onStart()
        AppVisibility.onStart()
        // Modo "Com o app aberto" (issue #95): ouve enquanto o Lume está na tela.
        AppOpenListening.onAppStart(this)
    }

    override fun onStop() {
        AppVisibility.onStop()
        AppOpenListening.onAppStop(this, changingConfigurations = isChangingConfigurations)
        super.onStop()
    }

    companion object {
        const val EXTRA_FROM_PANEL = "com.tiago.androidassistant.extra.FROM_PANEL"
    }
}
