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

    /** Estado do aparelho e ferramentas do turno, para a instrução de modo (ADR 0024). */
    data class AgentContext(
        val locked: Boolean,
        val homeAssistant: Boolean,
        val webSearch: Boolean,
    )

    val MODE_LOCKED: String = """
        Estado do celular agora: BLOQUEADO. Com o celular bloqueado você só pode consultar informações gerais, como o estado da casa, data e hora e buscas na web.
        Não ligue, desligue nem altere nada, e não fale de dados pessoais como agenda, listas ou mensagens. Se o pedido exigir isso, diga em uma frase curta que é preciso desbloquear o celular.
    """.trimIndent()

    val MODE_UNLOCKED: String = """
        Estado do celular agora: DESBLOQUEADO.
        Nesta versão você só consulta informações; ainda não consegue ligar, desligar nem alterar nada na casa. Se pedirem uma ação, diga isso com franqueza em uma frase curta.
    """.trimIndent()

    /**
     * Prompt base + instrução de modo (quando há [agent], a cada turno) + instruções extras do
     * usuário; só o base quando não há nenhum dos dois.
     */
    fun compose(userPrompt: String?, agent: AgentContext? = null): String {
        val extra = userPrompt?.trim().orEmpty()
        if (extra.isEmpty() && agent == null) return BASE
        return buildString {
            append(BASE)
            if (agent != null) {
                append("\n\n").append(if (agent.locked) MODE_LOCKED else MODE_UNLOCKED)
                toolsGuidance(agent)?.let { append("\n").append(it) }
            }
            if (extra.isNotEmpty()) {
                append("\n\nInstruções adicionais do usuário (mantenha a identidade de Lume e as regras de fala acima):\n")
                append(extra)
            }
        }
    }

    private fun toolsGuidance(agent: AgentContext): String? {
        if (!agent.homeAssistant && !agent.webSearch) return null
        return buildList {
            add("Use ferramentas só quando precisar de informação que você não tem; chame a ferramenta direto, sem anunciar antes.")
            if (agent.homeAssistant) {
                add("Para a casa, prefira GetLiveContext com filtros de área, domínio ou nome, para trazer só o necessário.")
            }
            if (agent.webSearch) add("Para notícias e fatos atuais, use buscar_web.")
            add("Responda com base no resultado. Se uma ferramenta falhar ou for recusada, diga isso em poucas palavras e não tente de novo.")
        }.joinToString(" ")
    }
}
