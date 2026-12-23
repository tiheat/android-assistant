package com.tiago.androidassistant.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import com.tiago.androidassistant.ui.designsystem.AppearanceSettings
import com.tiago.androidassistant.ui.designsystem.LumeSystemBars
import com.tiago.androidassistant.ui.designsystem.LumeTheme
import kotlinx.coroutines.flow.Flow

/**
 * Aplica o tema/modo de aparência salvos (DataStore) ao app e ao painel do assistente; muda na
 * hora quando o usuário troca em Configurações. Até a primeira leitura (milissegundos) não desenha
 * nada, para não piscar o tema padrão sobre o escolhido.
 */
@Composable
fun AppThemeHost(appearance: Flow<AppearanceSettings>, systemBars: Boolean = false, content: @Composable () -> Unit) {
    val settings by appearance.collectAsState(initial = null)
    val current = settings ?: return
    LumeTheme(themeId = current.themeId, appearanceMode = current.mode) {
        if (systemBars) LumeSystemBars()
        content()
    }
}
