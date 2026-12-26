package com.tiago.androidassistant.agent

import com.tiago.androidassistant.llm.ToolDefinition
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.add
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.putJsonObject

/**
 * O que o turno oferece ao modelo (ADR 0024): os servidores MCP do perfil, com `allowed_tools`
 * restrito ao que [ToolPolicy] permite no modo, e as funções locais ligadas ([WEB_SEARCH]).
 * Fase 5 acrescenta aqui as ferramentas do aparelho (com toggles e permissões).
 */
object ToolRegistry {
    /** Busca web do LiteLLM, exposta ao modelo como função local (o LiteLLM não a lista em `tools`). */
    const val WEB_SEARCH = "buscar_web"
    const val WEB_SEARCH_QUERY = "consulta"

    /** Ferramenta de busca configurada no LiteLLM (`/v1/search/{tool}`), confirmada no spike. */
    const val LITELLM_SEARCH_TOOL = "perplexity_search"

    private val webSearchParameters: JsonObject = buildJsonObject {
        put("type", "object")
        putJsonObject("properties") {
            putJsonObject(WEB_SEARCH_QUERY) {
                put("type", "string")
                put("description", "O que pesquisar, em poucas palavras e em português.")
            }
        }
        putJsonArray("required") { add(WEB_SEARCH_QUERY) }
    }

    val webSearchDefinition = ToolDefinition.Function(
        name = WEB_SEARCH,
        description = "Pesquisa na web informações atuais (notícias, fatos recentes, horários, preços, resultados). " +
            "Devolve títulos, datas, trechos e endereços das páginas.",
        parameters = webSearchParameters,
    )

    fun localTools(profile: AgentProfile): Set<String> =
        if (profile.toolsEnabled && profile.webSearch) setOf(WEB_SEARCH) else emptySet()

    fun definitions(turn: AgentTurn): List<ToolDefinition> {
        val profile = turn.profile
        if (!profile.toolsEnabled) return emptyList()
        return buildList {
            profile.mcpServers.forEach { server ->
                add(ToolDefinition.Mcp(serverLabel = server, allowedTools = ToolPolicy.allowedToolNames(server, turn.mode)))
            }
            if (WEB_SEARCH in localTools(profile)) add(webSearchDefinition)
        }
    }
}
