package com.tiago.androidassistant.launcher

import android.content.ComponentName
import android.content.Context
import android.content.pm.PackageManager
import com.tiago.androidassistant.ui.designsystem.LumeThemeId
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.distinctUntilChanged

/**
 * Ícone do launcher por tema (ADR 0023). Cada tema do Lume tem um `activity-alias` LAUNCHER no
 * manifest; o alias do tema salvo fica habilitado e os outros desabilitados.
 * [className] precisa bater com o `android:name` do alias (namespace + nome relativo).
 */
enum class LauncherIcon(val theme: LumeThemeId, val className: String) {
    CREME(LumeThemeId.CREME, "$PACKAGE.LauncherCreme"),
    MARE(LumeThemeId.MARE, "$PACKAGE.LauncherMare"),
    LAVANDA(LumeThemeId.LAVANDA, "$PACKAGE.LauncherLavanda"),
    FLORESTA(LumeThemeId.FLORESTA, "$PACKAGE.LauncherFloresta"),
    ;

    companion object {
        fun forTheme(theme: LumeThemeId): LauncherIcon = entries.first { it.theme == theme }
    }
}

private const val PACKAGE = "com.tiago.androidassistant"

/** Liga/desliga componentes do launcher (fake nos testes JVM). */
interface LauncherComponents {
    /** Estado atual efetivo (manifest + override) do alias. */
    fun isEnabled(icon: LauncherIcon): Boolean

    fun setEnabled(icon: LauncherIcon, enabled: Boolean)
}

/** Leva o launcher ao ícone do tema. Idempotente: não mexe no que já está certo. */
class LauncherIconSync(private val components: LauncherComponents) {
    /** Liga o alias do tema antes de desligar os outros, para nunca ficar sem ícone no launcher. */
    fun apply(theme: LumeThemeId) {
        val target = LauncherIcon.forTheme(theme)
        if (!components.isEnabled(target)) components.setEnabled(target, true)
        LauncherIcon.entries.filter { it != target && components.isEnabled(it) }
            .forEach { components.setEnabled(it, false) }
    }

    /**
     * Aplica o tema atual e cada troca seguinte (primeiro start, upgrade, boot e troca em runtime),
     * mas **só com o app em segundo plano**: desabilitar o alias pelo qual a task foi aberta
     * fecha a task na hora (Android 15+ no emulador; reportado como "fecha ao trocar de tema"),
     * então a troca de ícone espera [BACKGROUND_GRACE_MS] depois de o app sair da tela.
     * Voltar ao app antes disso cancela a espera.
     */
    suspend fun follow(themes: Flow<LumeThemeId>, foreground: Flow<Boolean>) {
        combine(themes.distinctUntilChanged(), foreground.distinctUntilChanged()) { theme, fg -> theme to fg }
            .collectLatest { (theme, fg) ->
                if (fg) return@collectLatest
                delay(BACKGROUND_GRACE_MS)
                runCatching { apply(theme) }
            }
    }

    companion object {
        /** Folga para recriações (rotação, troca de Activity) não contarem como "foi para o fundo". */
        const val BACKGROUND_GRACE_MS = 1_500L
    }
}

class AndroidLauncherComponents(context: Context) : LauncherComponents {
    private val appContext = context.applicationContext
    private val pm = appContext.packageManager

    private fun name(icon: LauncherIcon) = ComponentName(appContext.packageName, icon.className)

    override fun isEnabled(icon: LauncherIcon): Boolean =
        when (pm.getComponentEnabledSetting(name(icon))) {
            PackageManager.COMPONENT_ENABLED_STATE_ENABLED -> true
            PackageManager.COMPONENT_ENABLED_STATE_DISABLED -> false
            else -> icon == LauncherIcon.CREME // DEFAULT = valor do manifest (só o Creme é enabled)
        }

    override fun setEnabled(icon: LauncherIcon, enabled: Boolean) {
        pm.setComponentEnabledSetting(
            name(icon),
            if (enabled) PackageManager.COMPONENT_ENABLED_STATE_ENABLED else PackageManager.COMPONENT_ENABLED_STATE_DISABLED,
            PackageManager.DONT_KILL_APP,
        )
    }
}

/** Diz se alguma Activity do app está visível (started); alimenta [LauncherIconSync.follow]. */
class ForegroundTracker : android.app.Application.ActivityLifecycleCallbacks {
    private var started = 0
    private val state = kotlinx.coroutines.flow.MutableStateFlow(false)
    val foreground: kotlinx.coroutines.flow.StateFlow<Boolean> = state

    override fun onActivityStarted(activity: android.app.Activity) {
        started++
        state.value = true
    }

    override fun onActivityStopped(activity: android.app.Activity) {
        started = (started - 1).coerceAtLeast(0)
        state.value = started > 0
    }

    override fun onActivityCreated(activity: android.app.Activity, savedInstanceState: android.os.Bundle?) = Unit
    override fun onActivityResumed(activity: android.app.Activity) = Unit
    override fun onActivityPaused(activity: android.app.Activity) = Unit
    override fun onActivitySaveInstanceState(activity: android.app.Activity, outState: android.os.Bundle) = Unit
    override fun onActivityDestroyed(activity: android.app.Activity) = Unit
}
