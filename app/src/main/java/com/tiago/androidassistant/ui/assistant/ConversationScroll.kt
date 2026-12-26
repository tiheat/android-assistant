package com.tiago.androidassistant.ui.assistant

import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue

/**
 * Quando a conversa rola sozinha para a última mensagem (ADR 0032): ao chegar mensagem nova ou a
 * resposta crescer. Recriar a tela (rotação) com a mesma conversa não rola: o `LazyListState`
 * restaurado mantém onde o usuário estava lendo.
 */
object ConversationScroll {
    /** Muda quando a última mensagem cresce ou suas ações mudam de estado. */
    fun progress(last: com.tiago.androidassistant.core.ConversationMessage?): Int =
        if (last == null) 0 else last.text.length * 31 + last.actions.hashCode()

    fun key(count: Int, lastLength: Int): String = "$count:$lastLength"

    fun shouldScroll(lastScrolledFor: String?, count: Int, lastLength: Int): Boolean =
        count > 0 && lastScrolledFor != key(count, lastLength)
}

/** Rola [listState] até o fim nas mudanças da conversa, sem desfazer a posição restaurada. */
@Composable
internal fun AutoScrollToEnd(listState: LazyListState, count: Int, lastLength: Int) {
    var scrolledFor by rememberSaveable { mutableStateOf<String?>(null) }
    LaunchedEffect(count, lastLength) {
        val scroll = ConversationScroll.shouldScroll(scrolledFor, count, lastLength)
        scrolledFor = ConversationScroll.key(count, lastLength)
        if (scroll) listState.animateScrollToItem(count - 1)
    }
}
