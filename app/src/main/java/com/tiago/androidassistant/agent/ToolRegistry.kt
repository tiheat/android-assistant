package com.tiago.androidassistant.agent

import com.tiago.androidassistant.llm.ToolDefinition
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.add
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.putJsonObject

/**
 * O que o turno oferece ao modelo (ADRs 0024 e 0026): os servidores MCP do perfil (bloqueado, com
 * `allowed_tools` restrito ao que [ToolPolicy] permite; desbloqueado, sem filtro) e as funções
 * locais: [WEB_SEARCH] (se ligada) e, só com o celular bloqueado, [REQUEST_UNLOCK].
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

    /**
     * Pedido de desbloqueio (Fase 3): o modelo chama quando o pedido exige o celular desbloqueado;
     * o app fala a frase, guarda o pedido pendente e retoma depois do desbloqueio.
     */
    const val REQUEST_UNLOCK = "solicitar_desbloqueio"
    const val REQUEST_UNLOCK_REASON = "motivo"

    /** Aceito e ignorado: o app reenvia o texto original do usuário, nunca o resumo do modelo. */
    const val REQUEST_UNLOCK_REQUEST = "pedido"

    val requestUnlockDefinition = ToolDefinition.Function(
        name = REQUEST_UNLOCK,
        description = "Pede ao usuário que desbloqueie o celular. Use quando o pedido exigir ligar, desligar ou " +
            "alterar algo, ou dados pessoais, enquanto o celular está bloqueado. O app fala o pedido de " +
            "desbloqueio e retoma o pedido original depois; não responda nada além de chamar esta ferramenta.",
        parameters = buildJsonObject {
            put("type", "object")
            putJsonObject("properties") {
                putJsonObject(REQUEST_UNLOCK_REASON) {
                    put("type", "string")
                    put(
                        "description",
                        "O que será feito depois do desbloqueio, em poucas palavras e começando por um verbo no " +
                            "infinitivo (ex.: acender a luz da cozinha).",
                    )
                }
            }
            putJsonArray("required") { add(REQUEST_UNLOCK_REASON) }
        },
    )

    fun localTools(profile: AgentProfile): Set<String> =
        if (profile.toolsEnabled && profile.webSearch) setOf(WEB_SEARCH) else emptySet()

    /** Funções locais do turno: as do perfil e, com o celular bloqueado, [REQUEST_UNLOCK]. */
    fun localTools(turn: AgentTurn): Set<String> {
        val base = localTools(turn.profile)
        return if (turn.profile.toolsEnabled && turn.mode == AgentMode.LOCKED) base + REQUEST_UNLOCK else base
    }

    fun definitions(turn: AgentTurn): List<ToolDefinition> {
        val profile = turn.profile
        if (!profile.toolsEnabled) return emptyList()
        val locals = localTools(turn)
        return buildList {
            profile.mcpServers.forEach { server ->
                add(
                    ToolDefinition.Mcp(
                        serverLabel = server,
                        allowedTools = ToolPolicy.allowedToolNames(server, turn.mode, turn.lockedReversibleWrites),
                    ),
                )
            }
            if (WEB_SEARCH in locals) add(webSearchDefinition)
            if (REQUEST_UNLOCK in locals) add(requestUnlockDefinition)
        }
    }
}
