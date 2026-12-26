package com.tiago.androidassistant.agent

/**
 * Nível de risco de uma ferramenta (plano "ferramentas, MCP e modo bloqueado"; ADR 0024).
 * Desconhecida conta como [SENSITIVE].
 */
enum class ToolRisk {
    /** Estados, busca, data/hora: livre nos dois modos. */
    READ,

    /** Leitura de dados pessoais (agenda, listas): só desbloqueado. */
    READ_PRIVATE,

    /** Ligar/desligar, luz, clima, mídia, timers (Fase 4). */
    WRITE_REVERSIBLE,

    /** Scripts, avisos a terceiros, apagar, qualquer ferramenta desconhecida (Fase 4). */
    SENSITIVE,
}

/** De onde vem a ferramenta pedida pelo modelo. */
sealed interface ToolTarget {
    /** Ferramenta de um servidor MCP do LiteLLM: [tool] é o nome sem o prefixo `<servidor>-`. */
    data class Mcp(val server: String, val tool: String) : ToolTarget

    /** Função local do app (ex.: [ToolRegistry.WEB_SEARCH]). */
    data class Local(val name: String) : ToolTarget

    /** Nome que não bate com nada oferecido no turno. */
    data object Unknown : ToolTarget
}

data class ToolInfo(val name: String, val target: ToolTarget, val risk: ToolRisk)

sealed interface ToolDecision {
    data object Allow : ToolDecision

    /** Recusada pela guarda do app; [message] vai ao modelo como resultado de erro. */
    data class Deny(val message: String) : ToolDecision
}

/**
 * Guarda do app, aplicada **sempre** (no modo padrão e com perfis separados): filtra o que vai no
 * request e decide na execução. Fase 2: só leitura nos dois modos ([READ] livre; [READ_PRIVATE]
 * só desbloqueado). Escrita e sensível ficam recusadas até as Fases 3/4 (desbloqueio e
 * confirmação), que ampliam [allowedRisks] sem mudar a classificação.
 */
object ToolPolicy {
    /** Ferramentas de leitura conhecidas do Home Assistant (nome sem namespace). */
    val READ_TOOLS: Set<String> = setOf(
        "GetLiveContext",
        "GetDateTime",
        "HassGetState",
        "HassGetWeather",
        "HassGetCurrentDate",
        "HassGetCurrentTime",
    )

    /** Leituras privadas conhecidas (agenda e listas). */
    val PRIVATE_READ_TOOLS: Set<String> = setOf("calendar_get_events", "todo_get_items")

    /** Namespaces que o HA usa no MCP (`homeassistant__GetLiveContext`, `llm__GetDateTime`). */
    val HA_NAMESPACES: List<String> = listOf("homeassistant", "llm")

    private const val NAMESPACE_SEPARATOR = "__"

    /** Nome sem namespace: `homeassistant__GetLiveContext` → `GetLiveContext`. */
    fun baseName(tool: String): String = tool.substringAfterLast(NAMESPACE_SEPARATOR)

    fun riskOfMcp(tool: String): ToolRisk {
        val base = baseName(tool)
        return when {
            base in READ_TOOLS -> ToolRisk.READ
            base in PRIVATE_READ_TOOLS -> ToolRisk.READ_PRIVATE
            // Intents do Assist (HassTurnOn/Off, HassLightSet, HassClimate..., HassMedia...).
            base.startsWith("Hass") -> ToolRisk.WRITE_REVERSIBLE
            else -> ToolRisk.SENSITIVE
        }
    }

    /** Riscos que podem executar em cada modo (Fase 2: só leitura). */
    fun allowedRisks(mode: AgentMode): Set<ToolRisk> = when (mode) {
        AgentMode.LOCKED -> setOf(ToolRisk.READ)
        AgentMode.UNLOCKED -> setOf(ToolRisk.READ, ToolRisk.READ_PRIVATE)
    }

    /**
     * Identifica o pedido [name] do modelo: função local conhecida, `<servidor>-<ferramenta>` de
     * um dos [servers] do turno (o rótulo mais longo vence) ou desconhecida.
     */
    fun classify(name: String, servers: List<String>, localTools: Set<String>): ToolInfo {
        val trimmed = name.trim()
        if (trimmed in localTools) return ToolInfo(trimmed, ToolTarget.Local(trimmed), ToolRisk.READ)
        val server = servers.filter { trimmed.startsWith("$it-") && trimmed.length > it.length + 1 }.maxByOrNull { it.length }
            ?: return ToolInfo(trimmed, ToolTarget.Unknown, ToolRisk.SENSITIVE)
        val tool = trimmed.removePrefix("$server-")
        return ToolInfo(trimmed, ToolTarget.Mcp(server, tool), riskOfMcp(tool))
    }

    fun decide(info: ToolInfo, mode: AgentMode): ToolDecision {
        if (info.target == ToolTarget.Unknown) return ToolDecision.Deny(ToolMessages.UNKNOWN_TOOL)
        if (info.risk in allowedRisks(mode)) return ToolDecision.Allow
        // Leitura privada bloqueada: desbloquear resolve. Escrita/sensível: nem desbloqueado na
        // Fase 2 (a Fase 3 troca isto por `solicitar_desbloqueio`, a 4 pela confirmação por voz).
        return ToolDecision.Deny(
            if (info.risk == ToolRisk.READ_PRIVATE) ToolMessages.DENIED_LOCKED else ToolMessages.DENIED_NOT_YET,
        )
    }

    /**
     * Nomes para o `allowed_tools` do servidor MCP no request: as leituras permitidas no modo, em
     * todas as grafias que o LiteLLM pode comparar (sem namespace, com namespace do HA e com o
     * prefixo `<servidor>-`). Nomes a mais num allowlist não liberam nada.
     */
    fun allowedToolNames(server: String, mode: AgentMode): List<String> {
        val bases = buildList {
            if (ToolRisk.READ in allowedRisks(mode)) addAll(READ_TOOLS)
            if (ToolRisk.READ_PRIVATE in allowedRisks(mode)) addAll(PRIVATE_READ_TOOLS)
        }
        return bases.flatMap { base ->
            val namespaced = HA_NAMESPACES.map { "$it$NAMESPACE_SEPARATOR$base" }
            listOf(base) + namespaced + (listOf(base) + namespaced).map { "$server-$it" }
        }.distinct()
    }
}

/** Textos devolvidos ao modelo como resultado de ferramenta (o modelo fala ao usuário). */
object ToolMessages {
    const val DENIED_LOCKED =
        "Recusado pelo app: o celular está bloqueado e, assim, só consultas são permitidas. " +
            "Não tente de novo; diga ao usuário, em uma frase curta, que é preciso desbloquear o celular e repetir o pedido."
    const val DENIED_NOT_YET =
        "Recusado pelo app: nesta versão o assistente só consulta informações; ações que mudam algo ainda não estão disponíveis. " +
            "Não tente de novo; explique isso ao usuário em uma frase curta."
    const val UNKNOWN_TOOL =
        "Recusado pelo app: ferramenta desconhecida ou não oferecida neste momento. Não tente de novo; responda sem ela."
    const val UNAVAILABLE = "Ferramenta indisponível neste aparelho. Responda sem ela."
    const val TIMEOUT = "A ferramenta demorou demais e foi interrompida. Diga ao usuário que não conseguiu consultar agora."
    const val INVALID_ARGUMENTS = "Argumentos inválidos (JSON esperado). Corrija os argumentos ou responda sem a ferramenta."
}
