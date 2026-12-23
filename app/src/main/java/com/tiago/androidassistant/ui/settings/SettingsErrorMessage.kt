package com.tiago.androidassistant.ui.settings

import com.tiago.androidassistant.llm.LlmException

/** Mensagem do Testar conexão sem expor corpo HTTP nem fragmento SSE bruto. */
internal fun settingsErrorMessage(error: Throwable): String =
    (error as? LlmException.Http)?.userMessage ?: error.message ?: error.javaClass.simpleName
