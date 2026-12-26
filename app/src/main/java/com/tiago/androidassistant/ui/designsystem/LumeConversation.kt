package com.tiago.androidassistant.ui.designsystem

import androidx.compose.animation.animateContentSize
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Icon
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription

/*
 * Itens do modo agêntico na conversa (issue #80): fala intermediária e cartão de ações. A bolha
 * do usuário e a da resposta final continuam em [LumeMessageBubble]. Especificação em
 * docs/design/lume-v2/design-system.md ("Conversa do modo agêntico").
 */

/**
 * Fala intermediária do assistente ("Um momento, vou verificar.", "Tentando de novo…", texto
 * antes das ferramentas, pergunta de confirmação): à esquerda, mais discreta que a resposta final
 * — `surfaceContainer` sem borda, `bodyMedium`, rótulo próprio e no máximo ~85% da largura.
 */
@Composable
fun LumeInterimBubble(roleLabel: String, text: String, modifier: Modifier = Modifier) {
    val colors = AppTheme.colors
    Column(modifier = modifier.fillMaxWidth(), horizontalAlignment = Alignment.Start) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            LumeOrb(LumeOrbPhase.IDLE, AppTheme.sizes.orbAvatar, ringed = false, showFace = false, animate = false)
            Spacer(Modifier.width(AppTheme.spacing.xs - AppTheme.spacing.hairline))
            LumeSectionLabel(roleLabel)
        }
        Spacer(Modifier.height(AppTheme.spacing.xxs))
        Box(Modifier.fillMaxWidth(INTERIM_MAX_WIDTH), contentAlignment = Alignment.CenterStart) {
            Surface(
                shape = AppTheme.shapes.bubbleAssistant,
                color = colors.surfaceContainer,
                contentColor = colors.onBackground,
                modifier = Modifier.animateContentSize(AppTheme.animations.content()),
            ) {
                Text(
                    text,
                    style = AppTheme.typography.bodyMedium,
                    modifier = Modifier.padding(horizontal = AppTheme.spacing.md, vertical = AppTheme.spacing.xs),
                )
            }
        }
    }
}

/** Fração máxima da largura da fala intermediária (a resposta final ocupa até a largura toda). */
private const val INTERIM_MAX_WIDTH = 0.85f

/** Aparência do estado de uma ação no cartão (o texto do estado vem da tela, em pt-BR). */
enum class LumeActionState {
    /** Executando (pontinhos). */
    RUNNING,

    /** Executado (ou desbloqueado e retomando). */
    DONE,

    /** Esperando o "sim" por voz. */
    CONFIRM,

    /** Esperando o desbloqueio do celular. */
    UNLOCK,

    /** Recusado, não autorizado ou interrompido: sem desfecho, sem erro. */
    STOPPED,

    /** Falhou ou tempo esgotado. */
    ERROR,
}

/** Uma linha do cartão: [label] em linguagem natural e [status] já traduzido. */
data class LumeActionItem(val label: String, val status: String, val state: LumeActionState)

private val LumeActionState.tone: LumeTone
    get() = when (this) {
        LumeActionState.RUNNING -> LumeTone.PRIMARY
        LumeActionState.DONE -> LumeTone.SUCCESS
        LumeActionState.CONFIRM, LumeActionState.UNLOCK -> LumeTone.WARNING
        LumeActionState.STOPPED -> LumeTone.NEUTRAL
        LumeActionState.ERROR -> LumeTone.ERROR
    }

/**
 * Cartão das ações de uma volta do modo agêntico: cabeçalho pequeno ([title]) e uma linha por
 * chamada, com marca tonal do estado (pontinhos, check, microfone, cadeado, x ou alerta), a
 * descrição e o desfecho. Cada linha é lida pelo leitor de tela como "descrição, estado".
 */
@Composable
fun LumeActionCard(title: String, items: List<LumeActionItem>, modifier: Modifier = Modifier) {
    val colors = AppTheme.colors
    Surface(
        shape = AppTheme.shapes.md,
        color = colors.surface,
        contentColor = colors.onBackground,
        border = BorderStroke(AppTheme.sizes.borderThin, colors.outline),
        modifier = modifier
            .fillMaxWidth()
            .animateContentSize(AppTheme.animations.content()),
    ) {
        Column(
            verticalArrangement = Arrangement.spacedBy(AppTheme.spacing.xs),
            modifier = Modifier.padding(horizontal = AppTheme.spacing.md, vertical = AppTheme.spacing.sm),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(LumeIcons.Sparkle, contentDescription = null, tint = colors.primary, modifier = Modifier.size(AppTheme.sizes.iconTiny))
                Spacer(Modifier.width(AppTheme.spacing.xs - AppTheme.spacing.hairline))
                Text(title.uppercase(), style = AppTheme.typography.overline, color = colors.muted)
            }
            for (item in items) LumeActionRowItem(item)
        }
    }
}

@Composable
private fun LumeActionRowItem(item: LumeActionItem) {
    val tone = item.state.tone
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier
            .fillMaxWidth()
            .semantics(mergeDescendants = true) { stateDescription = item.status },
    ) {
        Box(
            contentAlignment = Alignment.Center,
            modifier = Modifier
                .size(AppTheme.sizes.icon + AppTheme.spacing.xxs)
                .background(tone.container(), AppTheme.shapes.circle),
        ) {
            val icon = when (item.state) {
                LumeActionState.RUNNING -> null
                LumeActionState.DONE -> LumeIcons.Check
                LumeActionState.CONFIRM -> LumeIcons.Mic
                LumeActionState.UNLOCK -> LumeIcons.Lock
                LumeActionState.STOPPED -> LumeIcons.Close
                LumeActionState.ERROR -> LumeIcons.Warning
            }
            if (icon == null) {
                LumeTypingDots(color = tone.onContainer(), modifier = Modifier.size(AppTheme.sizes.iconTiny))
            } else {
                Icon(icon, contentDescription = null, tint = tone.onContainer(), modifier = Modifier.size(AppTheme.sizes.iconTiny))
            }
        }
        Spacer(Modifier.width(AppTheme.spacing.sm))
        Column(Modifier.weight(1f)) {
            Text(item.label, style = AppTheme.typography.bodyMedium, color = AppTheme.colors.onBackground)
            Text(item.status, style = AppTheme.typography.bodySmall, color = if (tone == LumeTone.NEUTRAL) AppTheme.colors.muted else tone.accent())
        }
    }
}
