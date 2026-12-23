package com.tiago.androidassistant.ui.settings

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import com.tiago.androidassistant.R
import com.tiago.androidassistant.data.TtsEngine
import com.tiago.androidassistant.data.VoicePreset
import com.tiago.androidassistant.data.VoicePresets
import com.tiago.androidassistant.data.VoiceSettings
import com.tiago.androidassistant.ui.designsystem.AppTheme
import com.tiago.androidassistant.ui.designsystem.LumeActionRow
import com.tiago.androidassistant.ui.designsystem.LumeBadge
import com.tiago.androidassistant.ui.designsystem.LumeButton
import com.tiago.androidassistant.ui.designsystem.LumeButtonVariant
import com.tiago.androidassistant.ui.designsystem.LumeCard
import com.tiago.androidassistant.ui.designsystem.LumeExpandable
import com.tiago.androidassistant.ui.designsystem.LumeIcons
import com.tiago.androidassistant.ui.designsystem.LumeNotice
import com.tiago.androidassistant.ui.designsystem.LumeOption
import com.tiago.androidassistant.ui.designsystem.LumeOptionList
import com.tiago.androidassistant.ui.designsystem.LumeSegment
import com.tiago.androidassistant.ui.designsystem.LumeSegmented
import com.tiago.androidassistant.ui.designsystem.LumeSettingsSection
import com.tiago.androidassistant.ui.designsystem.LumeText
import com.tiago.androidassistant.ui.designsystem.LumeTextField
import com.tiago.androidassistant.ui.designsystem.LumeTone

/** Estado da seção Voz (sem estado próprio, para previews e testes). */
data class VoiceForm(
    val voice: VoiceSettings = VoiceSettings(),
    val busy: Boolean = false,
    val previewing: Boolean = false,
    val feedback: Feedback? = null,
)

/** Regras puras da seção Voz (testáveis na JVM). */
object VoiceSettingsUi {
    val engines: List<TtsEngine> = listOf(TtsEngine.ANDROID, TtsEngine.LITELLM)

    /** Índice do estilo do Lume escolhido, ou -1 quando voz/tom foram personalizados. */
    fun presetIndex(voice: VoiceSettings): Int =
        VoicePresets.match(voice.voice, voice.instructions)?.let(VoicePresets.ALL::indexOf) ?: -1

    /** Índice da voz na lista, ou -1 para um nome fora da lista (ex.: alias do LiteLLM). */
    fun voiceIndex(voice: VoiceSettings): Int = VoicePresets.OPENAI_VOICES.indexOf(voice.voice.trim())

    fun applyPreset(voice: VoiceSettings, preset: VoicePreset): VoiceSettings =
        voice.copy(voice = preset.voice, instructions = preset.instructions)
}

/**
 * Configurações → **Voz**: motor (No aparelho / LiteLLM), estilos do Lume, voz, tom e modelo,
 * com "Salvar voz" e "Ouvir amostra". Segue o padrão de seções do DS (docs/design/lume-v2/README.md,
 * "Configurações extensíveis"); a URL base e a chave vêm da seção Conexão.
 */
@Composable
fun VoiceSettingsSection(
    form: VoiceForm,
    onChange: (VoiceSettings) -> Unit,
    onSave: () -> Unit,
    onPreview: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val voice = form.voice
    val remote = voice.engine == TtsEngine.LITELLM
    LumeSettingsSection(stringResource(R.string.settings_section_voice), modifier) {
        LumeCard {
            Column(verticalArrangement = Arrangement.spacedBy(AppTheme.spacing.md)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    LumeText(stringResource(R.string.settings_voice_title), AppTheme.typography.titleMedium, modifier = Modifier.weight(1f))
                    LumeBadge(
                        stringResource(if (remote) R.string.settings_voice_badge_cloud else R.string.settings_voice_badge_device),
                        if (remote) LumeTone.SECONDARY else LumeTone.SUCCESS,
                        dot = true,
                    )
                }
                LumeSegmented(
                    options = listOf(
                        LumeSegment(stringResource(R.string.settings_voice_engine_android)),
                        LumeSegment(stringResource(R.string.settings_voice_engine_litellm)),
                    ),
                    selectedIndex = VoiceSettingsUi.engines.indexOf(voice.engine),
                    onSelect = { onChange(voice.copy(engine = VoiceSettingsUi.engines[it])) },
                )
                if (remote) {
                    LumeNotice(
                        text = stringResource(R.string.settings_voice_privacy),
                        tone = LumeTone.WARNING,
                        title = stringResource(R.string.settings_voice_privacy_title),
                    )
                } else {
                    LumeText(stringResource(R.string.settings_voice_android_hint), AppTheme.typography.bodySmall, color = AppTheme.colors.muted)
                    VoiceActions(form, onSave, onPreview, showPreview = false)
                }
            }
        }
        if (remote) {
            LumeCard {
                Column(verticalArrangement = Arrangement.spacedBy(AppTheme.spacing.md)) {
                    val presetIndex = VoiceSettingsUi.presetIndex(voice)
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        LumeText(stringResource(R.string.settings_voice_preset_label), AppTheme.typography.titleMedium, modifier = Modifier.weight(1f))
                        if (presetIndex < 0) LumeBadge(stringResource(R.string.settings_voice_custom_badge), LumeTone.NEUTRAL)
                    }
                    LumeOptionList(
                        options = VoicePresets.ALL.map { LumeOption(stringResource(presetLabel(it)), stringResource(presetDescription(it))) },
                        selectedIndex = presetIndex,
                        onSelect = { onChange(VoiceSettingsUi.applyPreset(voice, VoicePresets.ALL[it])) },
                    )
                    if (presetIndex < 0) {
                        LumeText(stringResource(R.string.settings_voice_preset_custom), AppTheme.typography.bodySmall, color = AppTheme.colors.muted)
                    }
                }
            }
            LumeCard {
                Column(verticalArrangement = Arrangement.spacedBy(AppTheme.spacing.md)) {
                    LumeText(stringResource(R.string.settings_voice_tone_title), AppTheme.typography.titleMedium)
                    Column {
                        LumeText(stringResource(R.string.settings_voice_current, voice.voice), AppTheme.typography.bodyMedium)
                        LumeExpandable(stringResource(R.string.settings_voice_more, VoicePresets.OPENAI_VOICES.size)) {
                            LumeOptionList(
                                options = VoicePresets.OPENAI_VOICES.map { LumeOption(it) },
                                selectedIndex = VoiceSettingsUi.voiceIndex(voice),
                                onSelect = { onChange(voice.copy(voice = VoicePresets.OPENAI_VOICES[it])) },
                            )
                        }
                    }
                    LumeTextField(
                        value = voice.instructions,
                        onValueChange = { onChange(voice.copy(instructions = it)) },
                        label = stringResource(R.string.settings_voice_instructions_label),
                        placeholder = stringResource(R.string.settings_voice_instructions_hint),
                        singleLine = false,
                        minLines = 2,
                        maxLines = 5,
                    )
                    LumeTextField(
                        value = voice.model,
                        onValueChange = { onChange(voice.copy(model = it)) },
                        label = stringResource(R.string.settings_voice_model_label),
                        supporting = stringResource(R.string.settings_voice_model_hint),
                    )
                    VoiceActions(form, onSave, onPreview, showPreview = true)
                }
            }
        }
    }
}

@Composable
private fun VoiceActions(form: VoiceForm, onSave: () -> Unit, onPreview: () -> Unit, showPreview: Boolean) {
    form.feedback?.let { result ->
        LumeNotice(text = result.text, tone = if (result.isError) LumeTone.ERROR else LumeTone.SUCCESS)
    }
    LumeActionRow {
        LumeButton(
            stringResource(R.string.settings_voice_save),
            onSave,
            enabled = !form.busy,
            modifier = Modifier.weight(1f),
        )
        if (showPreview) {
            LumeButton(
                stringResource(if (form.previewing) R.string.settings_voice_preview_stop else R.string.settings_voice_preview),
                onPreview,
                variant = LumeButtonVariant.SOFT,
                icon = if (form.previewing) LumeIcons.Stop else LumeIcons.Headphones,
                enabled = !form.busy || form.previewing,
                modifier = Modifier.weight(1f),
            )
        }
    }
}

private fun presetLabel(preset: VoicePreset): Int = when (preset.id) {
    VoicePresets.SOFT.id -> R.string.settings_voice_preset_soft
    VoicePresets.BRIGHT.id -> R.string.settings_voice_preset_bright
    else -> R.string.settings_voice_preset_default
}

private fun presetDescription(preset: VoicePreset): Int = when (preset.id) {
    VoicePresets.SOFT.id -> R.string.settings_voice_preset_soft_desc
    VoicePresets.BRIGHT.id -> R.string.settings_voice_preset_bright_desc
    else -> R.string.settings_voice_preset_default_desc
}
