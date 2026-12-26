package com.tiago.androidassistant.ui.assistant

import androidx.compose.ui.unit.Dp

/**
 * Decisões de layout da tela principal por **altura disponível**, não por tipo de aparelho
 * (ADR 0029, issue #83). Os limites vêm do Design System (`AppTheme.sizes`).
 */
object AssistantLayout {
    /** Janela baixa (celular deitado): coluna do Lume ao lado da coluna do chat. */
    fun sideBySide(windowHeight: Dp, compactHeight: Dp): Boolean = windowHeight < compactHeight

    /**
     * Com o teclado aberto, avisos, "Sempre ouvindo" e botões principais saem se a altura livre
     * (janela menos teclado) ficar abaixo de [roomyHeight]. Lado a lado eles ficam na coluna do Lume,
     * que rola sem apertar o chat: lá nunca saem.
     */
    fun hideSecondary(typing: Boolean, sideBySide: Boolean, availableHeight: Dp, roomyHeight: Dp): Boolean =
        typing && !sideBySide && availableHeight < roomyHeight
}
