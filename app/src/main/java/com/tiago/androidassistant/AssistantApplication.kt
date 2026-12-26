package com.tiago.androidassistant

import android.app.Application
import com.tiago.androidassistant.launcher.AndroidLauncherComponents
import com.tiago.androidassistant.launcher.ForegroundTracker
import com.tiago.androidassistant.launcher.LauncherIconSync
import com.tiago.androidassistant.observability.SentrySetup
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch

/** Sobe o Sentry antes de qualquer Activity, Service ou Receiver do processo (ADR 0018). */
class AssistantApplication : Application() {
    private val appScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    override fun onCreate() {
        super.onCreate()
        SentrySetup.init(this)
        // Ícone do launcher acompanha o tema salvo (ADR 0023): sincroniza em todo start de processo
        // (primeiro launch, upgrade, boot) e a cada troca em Configurações > Aparência.
        // O ícone só troca com o app em segundo plano: desabilitar o alias aberto fecha a task.
        val tracker = ForegroundTracker()
        registerActivityLifecycleCallbacks(tracker)
        appScope.launch {
            val themes = AppContainer.get(this@AssistantApplication).settingsRepository.appearance
                .map { it.themeId }
                .catch { /* DataStore ilegível: mantém o ícone atual */ }
            LauncherIconSync(AndroidLauncherComponents(this@AssistantApplication)).follow(themes, tracker.foreground)
        }
    }
}
