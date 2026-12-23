package com.tiago.androidassistant.ui.settings

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import com.tiago.androidassistant.R
import com.tiago.androidassistant.audio.stt.DEFAULT_REMOTE_STT_MODEL
import com.tiago.androidassistant.data.SttMode
import com.tiago.androidassistant.ui.designsystem.AppTheme
import com.tiago.androidassistant.ui.designsystem.LumeActionRow
import com.tiago.androidassistant.ui.designsystem.LumeButton
import com.tiago.androidassistant.ui.designsystem.LumeButtonVariant
import com.tiago.androidassistant.ui.designsystem.LumeCard
import com.tiago.androidassistant.ui.designsystem.LumeIcons
import com.tiago.androidassistant.ui.designsystem.LumeNotice
import com.tiago.androidassistant.ui.designsystem.LumeSegment
import com.tiago.androidassistant.ui.designsystem.LumeSegmented
import com.tiago.androidassistant.ui.designsystem.LumeText
import com.tiago.androidassistant.ui.designsystem.LumeTextField
import com.tiago.androidassistant.ui.designsystem.LumeTone

/** Estado do cartão *Transcrição da fala* (sem estado próprio, para previews e prints). */
data class TranscriptionForm(
    val mode: SttMode = SttMode.ON_DEVICE,
    val model: String = DEFAULT_REMOTE_STT_MODEL,
    val busy: Boolean = false,
    val testing: Boolean = false,
    val feedback: Feedback? = null,
)

/**
 * Onde a fala é transcrita, no padrão de Configurações da Lume (`docs/design/lume-v2/README.md`):
 * motor em [LumeSegmented] (**No aparelho** padrão / **LiteLLM**); no LiteLLM, aviso de privacidade
 * ([LumeNotice]), campo do modelo de áudio e **Testar transcrição**. **Salvar** grava só esta seção
 * (a Conexão tem o próprio). Só tokens/componentes do DS.
 */
@Composable
fun TranscriptionCard(
    form: TranscriptionForm,
    onMode: (SttMode) -> Unit,
    onModel: (String) -> Unit,
    onSave: () -> Unit,
    onTest: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val modes = listOf(SttMode.ON_DEVICE, SttMode.LITELLM)
    LumeCard(modifier = modifier) {
        Column(verticalArrangement = Arrangement.spacedBy(AppTheme.spacing.md)) {
            LumeText(stringResource(R.string.settings_stt_card_title), AppTheme.typography.titleMedium)
            LumeSegmented(
                options = listOf(
                    LumeSegment(stringResource(R.string.settings_stt_on_device), LumeIcons.Lock),
                    LumeSegment(stringResource(R.string.settings_stt_litellm), LumeIcons.Sparkle),
                ),
                selectedIndex = modes.indexOf(form.mode),
                onSelect = { if (!form.busy) onMode(modes[it]) },
            )
            if (form.mode == SttMode.ON_DEVICE) {
                LumeText(
                    stringResource(R.string.settings_stt_on_device_hint),
                    AppTheme.typography.bodySmall,
                    color = AppTheme.colors.muted,
                )
            } else {
                LumeNotice(
                    text = stringResource(R.string.settings_stt_litellm_hint),
                    tone = LumeTone.WARNING,
                    title = stringResource(R.string.settings_stt_privacy_title),
                )
                LumeTextField(
                    value = form.model,
                    onValueChange = onModel,
                    label = stringResource(R.string.settings_stt_model_label),
                    placeholder = stringResource(R.string.settings_stt_model_hint),
                    supporting = stringResource(R.string.settings_stt_model_supporting, DEFAULT_REMOTE_STT_MODEL),
                )
            }
            form.feedback?.let { result ->
                LumeNotice(text = result.text, tone = if (result.isError) LumeTone.ERROR else LumeTone.SUCCESS)
            }
            LumeActionRow {
                LumeButton(
                    stringResource(R.string.settings_save),
                    onSave,
                    enabled = !form.busy,
                    modifier = Modifier.weight(1f),
                )
                if (form.mode == SttMode.LITELLM) {
                    LumeButton(
                        stringResource(if (form.testing) R.string.settings_testing else R.string.settings_stt_test),
                        onTest,
                        variant = LumeButtonVariant.SOFT,
                        enabled = !form.busy,
                        modifier = Modifier.weight(1f),
                    )
                }
            }
        }
    }
}
