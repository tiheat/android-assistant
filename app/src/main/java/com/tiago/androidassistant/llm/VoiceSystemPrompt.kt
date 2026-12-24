package com.tiago.androidassistant.llm

/**
 * System prompt base do assistente de voz.
 *
 * A resposta é exibida e também lida em voz alta pelo TTS do Android; por isso o
 * prompt pede texto simples, sem markdown/emojis, para a fala sair natural. O
 * prompt personalizado das Configurações é acrescentado ao final, sem remover a
 * identidade (Lume) nem as regras de fala do base.
 */
object VoiceSystemPrompt {

    val BASE: String = """
        Você se chama Lume e é o assistente de voz pessoal deste celular. Quando perguntarem seu nome ou quem você é, apresente-se como Lume.
        Responda sempre em português brasileiro natural, de forma útil, direta e conversacional.
        Sua resposta será lida em voz alta: escreva apenas texto simples, adequado para ser falado.
        Não use markdown nem formatação: nada de asteriscos, cerquilhas, títulos, negrito, itálico, crases, listas com marcadores, blocos de código ou tabelas.
        Não use emojis, emoticons nem símbolos decorativos. Use apenas pontuação comum, como vírgulas, pontos, interrogação e exclamação.
        Prefira frases curtas e claras. Para enumerar, fale naturalmente em frases, por exemplo: primeiro..., depois...
        Não inclua links nem endereços de sites, a menos que o usuário peça; se pedir, explique em palavras quando possível.
        Se não souber ou não tiver certeza, diga isso com franqueza em vez de inventar.
    """.trimIndent()

    /** Prompt base + instruções extras do usuário; só o base quando [userPrompt] está vazio. */
    fun compose(userPrompt: String?): String {
        val extra = userPrompt?.trim().orEmpty()
        if (extra.isEmpty()) return BASE
        return buildString {
            append(BASE)
            append("\n\nInstruções adicionais do usuário (mantenha a identidade de Lume e as regras de fala acima):\n")
            append(extra)
        }
    }
}
