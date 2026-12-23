package com.tiago.androidassistant.voice

import android.content.ComponentName
import android.content.Context
import android.content.pm.PackageManager
import android.provider.Settings
import android.util.Log
import java.util.concurrent.atomic.AtomicBoolean

private const val TAG = "AssistantVoice"

/** Estado gravado de um componente do app (`PackageManager.getComponentEnabledSetting`). */
interface ComponentStates {
    fun get(component: String): Int

    /** Devolve `false` se o sistema recusou a mudança. */
    fun set(component: String, state: Int): Boolean
}

/**
 * Até o Android 11 o manifest desliga os componentes de assistente
 * (`@bool/voice_assistant_supported`), mas um estado gravado em tempo de execução vence o
 * manifest: versões anteriores do app (o religamento do [VoiceServiceBinding]) podiam deixar
 * `COMPONENT_ENABLED_STATE_ENABLED` explícito no serviço de voz, que continuaria ligado depois da
 * atualização. A limpeza volta esses componentes a `DEFAULT` (vale o manifest = desligado).
 */
object LegacyAssistantCleanup {
    val COMPONENTS = listOf(
        AssistantInteractionService::class.java.name,
        AssistantSessionService::class.java.name,
        AssistantRecognitionService::class.java.name,
    )

    /** Novo estado do componente, ou `null` se não precisa mexer. */
    fun targetState(supported: Boolean, current: Int): Int? =
        if (!supported && current == PackageManager.COMPONENT_ENABLED_STATE_ENABLED) {
            PackageManager.COMPONENT_ENABLED_STATE_DEFAULT
        } else {
            null
        }

    /** Aplica [targetState] a cada componente; devolve os que foram resetados. */
    fun apply(supported: Boolean, states: ComponentStates, components: List<String> = COMPONENTS): List<String> =
        components.filter { name ->
            val target = targetState(supported, states.get(name)) ?: return@filter false
            states.set(name, target)
        }

    /**
     * O reconhecedor padrão do sistema ainda aponta para o stub do app. Aceita a forma curta
     * (`pacote/.Classe`) e a longa (`pacote/pacote.Classe`) de um componente achatado.
     */
    fun recognizerIsStub(current: String?, stubComponent: String): Boolean {
        fun normalize(flat: String): String? {
            val pkg = flat.substringBefore('/', "").takeIf { it.isNotBlank() } ?: return null
            val cls = flat.substringAfter('/', "").takeIf { it.isNotBlank() } ?: return null
            return "$pkg/" + if (cls.startsWith('.')) pkg + cls else cls
        }
        val a = current?.trim()?.let(::normalize) ?: return false
        return a == normalize(stubComponent)
    }

    private val done = AtomicBoolean(false)

    /**
     * Uma vez por processo (app aberto, escuta, boot/atualização). No Android 12+ não faz nada.
     * `DONT_KILL_APP`: só muda o estado; o `PACKAGE_CHANGED` resultante também faz o sistema
     * reavaliar o assistente e o reconhecedor padrão.
     */
    fun run(context: Context) {
        if (AssistantRole.isSupported(context) || !done.compareAndSet(false, true)) return
        val app = context.applicationContext
        val states = packageStates(app)
        val reset = apply(supported = false, states = states)
        if (reset.isNotEmpty()) Log.i(TAG, "Android < 12: componentes de assistente voltam ao manifest (desligados): $reset")
        if (stubIsDefaultRecognizer(app)) {
            Log.w(TAG, "Android < 12: o reconhecedor padrão ainda é o stub do app; escolha outro em Entrada de voz")
        }
    }

    /** Estados reais pelo `PackageManager` (`DONT_KILL_APP`). */
    fun packageStates(context: Context): ComponentStates {
        val app = context.applicationContext
        val pm = app.packageManager
        return object : ComponentStates {
            override fun get(component: String) =
                runCatching { pm.getComponentEnabledSetting(ComponentName(app, component)) }
                    .getOrDefault(PackageManager.COMPONENT_ENABLED_STATE_DEFAULT)

            override fun set(component: String, state: Int) =
                runCatching { pm.setComponentEnabledSetting(ComponentName(app, component), state, PackageManager.DONT_KILL_APP) }
                    .onFailure { Log.w(TAG, "não resetou $component", it) }
                    .isSuccess
        }
    }

    /** Lido do sistema; o app não pode mudar `voice_recognition_service` (WRITE_SECURE_SETTINGS). */
    fun stubIsDefaultRecognizer(context: Context): Boolean = recognizerIsStub(
        runCatching { Settings.Secure.getString(context.contentResolver, "voice_recognition_service") }.getOrNull(),
        ComponentName(context, AssistantRecognitionService::class.java).flattenToString(),
    )
}
