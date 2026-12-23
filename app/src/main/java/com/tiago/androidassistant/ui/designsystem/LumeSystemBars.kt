package com.tiago.androidassistant.ui.designsystem

import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.enableEdgeToEdge
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.platform.LocalContext

/** Ícones da barra de status/navegação seguem o modo efetivo do Lume (não só o do sistema). */
@Composable
fun LumeSystemBars() {
    val activity = LocalContext.current as? ComponentActivity ?: return
    val isDark = AppTheme.isDark
    LaunchedEffect(isDark) {
        val transparent = android.graphics.Color.TRANSPARENT
        val style = if (isDark) SystemBarStyle.dark(transparent) else SystemBarStyle.light(transparent, transparent)
        activity.enableEdgeToEdge(statusBarStyle = style, navigationBarStyle = style)
    }
}
