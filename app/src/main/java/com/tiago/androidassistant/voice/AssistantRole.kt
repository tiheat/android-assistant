package com.tiago.androidassistant.voice

import android.app.role.RoleManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.os.Build
import android.provider.Settings
import android.service.voice.VoiceInteractionService
import com.tiago.androidassistant.R

/** Um jeito de levar o usuário a escolher o assistente digital, em ordem de preferência. */
enum class RolePickerStep {
    /** `RoleManager.createRequestRoleIntent(ROLE_ASSISTANT)` (API 29+, se o sistema aceitar). */
    REQUEST_ROLE,

    /** `Settings.ACTION_VOICE_INPUT_SETTINGS`: no Galaxy A32 abre "Aplic. auxílio aparelho". */
    VOICE_INPUT_SETTINGS,

    /** `Settings.ACTION_MANAGE_DEFAULT_APPS_SETTINGS`: lista "Apps padrão". */
    DEFAULT_APPS_SETTINGS,
}

/** Papel de assistente padrão (`ROLE_ASSISTANT`) deste app. */
object AssistantRole {

    /**
     * O app só se oferece como assistente digital no Android 12+ (`@bool/voice_assistant_supported`,
     * `values-v31`): até o 11 o `recognitionService` do assistente vira o reconhecedor padrão do
     * sistema e o stub quebraria o ditado por voz dos outros apps.
     */
    fun isSupported(context: Context): Boolean = context.resources.getBoolean(R.bool.voice_assistant_supported)

    /** Mesma regra do recurso, para testes e decisões sem `Context`. */
    fun isSupported(sdkInt: Int): Boolean = sdkInt >= Build.VERSION_CODES.S

    /**
     * Passos a tentar, do mais direto ao mais genérico. O pedido pelo RoleManager vem
     * primeiro quando o papel existe; se o sistema não mostrar o diálogo (o papel de
     * assistente costuma não ser "requestable") ou o usuário recusar, a tela abre os ajustes.
     */
    fun pickerSteps(sdkInt: Int, roleAvailable: Boolean): List<RolePickerStep> = buildList {
        if (sdkInt >= Build.VERSION_CODES.Q && roleAvailable) add(RolePickerStep.REQUEST_ROLE)
        add(RolePickerStep.VOICE_INPUT_SETTINGS)
        add(RolePickerStep.DEFAULT_APPS_SETTINGS)
    }

    fun component(context: Context) = ComponentName(context, AssistantInteractionService::class.java)

    /** Este app é o assistente digital (serviço de voz ativo ou papel concedido). */
    fun isDefault(context: Context): Boolean {
        if (!isSupported(context)) return false
        if (runCatching { VoiceInteractionService.isActiveService(context, component(context)) }.getOrDefault(false)) {
            return true
        }
        return Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q && roleManager(context)?.let {
            it.isRoleAvailable(RoleManager.ROLE_ASSISTANT) && it.isRoleHeld(RoleManager.ROLE_ASSISTANT)
        } == true
    }

    fun roleAvailable(context: Context): Boolean =
        Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q &&
            roleManager(context)?.isRoleAvailable(RoleManager.ROLE_ASSISTANT) == true

    fun steps(context: Context): List<RolePickerStep> = pickerSteps(Build.VERSION.SDK_INT, roleAvailable(context))

    /** Intent do passo (`null` se não se aplica); quem abre trata ActivityNotFoundException. */
    fun intentFor(context: Context, step: RolePickerStep): Intent? =
        when (step) {
            RolePickerStep.REQUEST_ROLE -> if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                roleManager(context)?.createRequestRoleIntent(RoleManager.ROLE_ASSISTANT)
            } else {
                null
            }
            RolePickerStep.VOICE_INPUT_SETTINGS -> Intent(Settings.ACTION_VOICE_INPUT_SETTINGS)
            RolePickerStep.DEFAULT_APPS_SETTINGS -> Intent(Settings.ACTION_MANAGE_DEFAULT_APPS_SETTINGS)
        }

    private fun roleManager(context: Context): RoleManager? =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) context.getSystemService(RoleManager::class.java) else null
}
