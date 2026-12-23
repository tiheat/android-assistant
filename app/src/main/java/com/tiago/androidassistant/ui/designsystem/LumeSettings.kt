package com.tiago.androidassistant.ui.designsystem

import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.Role

/*
 * Padrão de Configurações do Lume (docs/design/lume-v2/README.md, "Configurações extensíveis"):
 *
 *   LumeSettingsScaffold(título, voltar) {
 *       LumeSettingsSection("Aparência") { LumeCard { … } }
 *       LumeSettingsSection("Sistema")   { LumeCard { … } }
 *       LumeSettingsSection("Escuta")    { LumeCard { … } }
 *       LumeSettingsSection("Voz")       { LumeCard { … } }   // ui/settings/VoiceSettingsSection.kt
 *       // Transcrição da fala (PR #12) entra aqui do mesmo jeito: LumeSettingsSection + LumeCard,
 *       // LumeOptionList (modelos), LumeSegmented (motor: No aparelho / LiteLLM), LumeTextField
 *       // e LumeNotice.
 *       LumeSettingsSection("Conexão")   { LumeCard { campos + Salvar/Testar } }
 *   }
 *
 * Cada seção é um rótulo em caixa alta + um ou mais cartões; nada de cores/medidas na tela.
 */

/** Estrutura da tela de Configurações: fundo Lume, cabeçalho e coluna rolável de seções. */
@Composable
fun LumeSettingsScaffold(
    title: String,
    backDescription: String,
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
    kicker: String? = null,
    content: @Composable ColumnScope.() -> Unit,
) {
    LumeBackground(modifier) {
        Column(
            Modifier
                .fillMaxSize()
                .systemBarsPadding()
                .imePadding(),
        ) {
            LumeTopBar(
                title = title,
                backDescription = backDescription,
                onBack = onBack,
                kicker = kicker,
                modifier = Modifier.padding(start = AppTheme.spacing.xxs, end = AppTheme.spacing.settingsH, top = AppTheme.spacing.xs),
            )
            Column(
                verticalArrangement = Arrangement.spacedBy(AppTheme.spacing.section),
                modifier = Modifier
                    .fillMaxSize()
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = AppTheme.spacing.settingsH, vertical = AppTheme.spacing.md),
                content = content,
            )
        }
    }
}

/** Seção de Configurações: rótulo em caixa alta + cartões. */
@Composable
fun LumeSettingsSection(label: String, modifier: Modifier = Modifier, content: @Composable ColumnScope.() -> Unit) {
    Column(modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(AppTheme.spacing.cardGap)) {
        LumeSectionLabel(label, Modifier.padding(start = AppTheme.spacing.xxs))
        content()
    }
}

/** Uma opção de [LumeOptionList]. */
data class LumeOption(val title: String, val description: String? = null)

/**
 * Lista de escolha única em linhas (ex.: voz/estilo do assistente, modelo de transcrição): cada
 * linha inteira é selecionável e mostra o `check` quando escolhida.
 */
@Composable
fun LumeOptionList(options: List<LumeOption>, selectedIndex: Int, onSelect: (Int) -> Unit, modifier: Modifier = Modifier) {
    val colors = AppTheme.colors
    Column(modifier.fillMaxWidth().selectableGroup(), verticalArrangement = Arrangement.spacedBy(AppTheme.spacing.xs)) {
        options.forEachIndexed { index, option ->
            val selected = index == selectedIndex
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = AppTheme.sizes.touchTarget)
                    .clip(AppTheme.shapes.md)
                    .border(
                        if (selected) AppTheme.sizes.borderSelected else AppTheme.sizes.borderThin,
                        if (selected) colors.primary else colors.outline,
                        AppTheme.shapes.md,
                    )
                    .selectable(selected = selected, role = Role.RadioButton, onClick = { onSelect(index) })
                    .padding(horizontal = AppTheme.spacing.md, vertical = AppTheme.spacing.sm - AppTheme.spacing.hairline),
            ) {
                Column(Modifier.weight(1f)) {
                    LumeText(option.title, AppTheme.typography.titleSmall)
                    option.description?.let { LumeText(it, AppTheme.typography.bodySmall, color = colors.muted) }
                }
                if (selected) {
                    Spacer(Modifier.width(AppTheme.spacing.xs))
                    Icon(LumeIcons.Check, contentDescription = null, tint = colors.primary, modifier = Modifier.size(AppTheme.sizes.icon))
                }
            }
        }
    }
}

/** Linha de nota com ícone (ex.: "As mudanças de aparência valem na hora…"). */
@Composable
fun LumeNote(text: String, modifier: Modifier = Modifier, icon: androidx.compose.ui.graphics.vector.ImageVector = LumeIcons.Sparkle) {
    Row(modifier.fillMaxWidth().padding(horizontal = AppTheme.spacing.xxs), verticalAlignment = Alignment.Top) {
        Icon(icon, contentDescription = null, tint = AppTheme.colors.primary, modifier = Modifier.size(AppTheme.sizes.iconSmall))
        Spacer(Modifier.width(AppTheme.spacing.sm))
        LumeText(text, AppTheme.typography.bodySmall, color = AppTheme.colors.muted)
    }
}

/** Grade de 2 colunas (cartões de tema). */
@Composable
fun <T> LumeGrid2(items: List<T>, modifier: Modifier = Modifier, cell: @Composable (T, Modifier) -> Unit) {
    Column(modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(AppTheme.spacing.cardGap)) {
        items.chunked(2).forEach { row ->
            Row(horizontalArrangement = Arrangement.spacedBy(AppTheme.spacing.cardGap)) {
                row.forEach { cell(it, Modifier.weight(1f)) }
                if (row.size == 1) Box(Modifier.weight(1f))
            }
        }
    }
}
