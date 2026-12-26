package com.tiago.androidassistant.agent

import com.tiago.androidassistant.llm.ToolCall
import com.tiago.androidassistant.llm.ToolDefinition
import kotlinx.coroutines.CancellationException
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull

/**
 * [AgentTools] do LiteLLM (ADR 0024): oferece o que o [ToolRegistry] monta para o turno e executa
 * só o que a [ToolPolicy] permite: MCP por `/mcp-rest/tools/call` e [ToolRegistry.WEB_SEARCH] pela
 * busca do LiteLLM. Recusa e falha viram resultado de erro (o modelo explica ao usuário). O log
 * leva só nome da ferramenta e desfecho, nunca argumentos, resultado ou chave.
 */
class LiteLlmAgentTools(
    private val client: RemoteToolClient,
    private val log: (String) -> Unit = {},
    private val maxResultChars: Int = MAX_RESULT_CHARS,
    private val searchResults: Int = SEARCH_RESULTS,
) : AgentTools {

    override fun definitions(turn: AgentTurn): List<ToolDefinition> = ToolRegistry.definitions(turn)

    override suspend fun run(call: ToolCall, turn: AgentTurn): ToolOutcome {
        val profile = turn.profile
        val info = ToolPolicy.classify(call.name, if (profile.toolsEnabled) profile.mcpServers else emptyList(), ToolRegistry.localTools(profile))
        val decision = ToolPolicy.decide(info, turn.mode)
        if (decision is ToolDecision.Deny) {
            log("Ferramenta recusada pela guarda: ${info.name.take(80)} (${info.risk}, ${turn.mode})")
            return ToolOutcome(decision.message, isError = true, denied = true)
        }
        val arguments = parseArguments(call.arguments)
            ?: return ToolOutcome(ToolMessages.INVALID_ARGUMENTS, isError = true)
        return try {
            when (val target = info.target) {
                is ToolTarget.Mcp -> {
                    val result = client.callMcp(turn.baseUrl, profile.apiKey, target.server, target.tool, arguments)
                    log("Ferramenta ${info.name.take(80)}: ${if (result.isError) "erro do servidor MCP" else "ok"}")
                    val text = result.text.ifBlank { if (result.isError) "A ferramenta falhou sem detalhes." else "(sem conteúdo)" }
                    ToolOutcome(truncate(text), isError = result.isError)
                }
                is ToolTarget.Local -> runLocal(target.name, arguments, turn)
                ToolTarget.Unknown -> ToolOutcome(ToolMessages.UNKNOWN_TOOL, isError = true, denied = true)
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: ToolCallException) {
            log("Ferramenta ${info.name.take(80)} falhou: ${e.status?.let { "HTTP $it" } ?: "rede/resposta"}")
            ToolOutcome("Erro: ${e.userMessage}", isError = true)
        } catch (e: Exception) {
            log("Ferramenta ${info.name.take(80)} falhou: ${e.javaClass.simpleName}")
            ToolOutcome("Erro ao executar a ferramenta.", isError = true)
        }
    }

    private suspend fun runLocal(name: String, arguments: JsonObject, turn: AgentTurn): ToolOutcome = when (name) {
        ToolRegistry.WEB_SEARCH -> {
            val query = listOf(ToolRegistry.WEB_SEARCH_QUERY, "query", "q")
                .firstNotNullOfOrNull { (arguments[it] as? JsonPrimitive)?.contentOrNull?.trim()?.takeIf(String::isNotEmpty) }
            if (query == null) {
                ToolOutcome(ToolMessages.INVALID_ARGUMENTS, isError = true)
            } else {
                val results = client.search(turn.baseUrl, turn.profile.apiKey, query.take(MAX_QUERY_CHARS), searchResults)
                log("Ferramenta $name: ${results.size} resultado(s)")
                ToolOutcome(truncate(formatSearch(results)))
            }
        }
        else -> ToolOutcome(ToolMessages.UNAVAILABLE, isError = true, denied = true)
    }

    private fun parseArguments(raw: String): JsonObject? {
        val text = raw.trim().ifEmpty { "{}" }
        return try {
            json.parseToJsonElement(text) as? JsonObject
        } catch (e: SerializationException) {
            null
        }
    }

    private fun truncate(text: String): String =
        if (text.length <= maxResultChars) text else text.take(maxResultChars) + TRUNCATED_SUFFIX

    companion object {
        /** ~4 mil tokens: o GetLiveContext sem filtro (~30 kB) estouraria o orçamento do turno. */
        const val MAX_RESULT_CHARS = 16_000
        const val SEARCH_RESULTS = 5
        private const val MAX_QUERY_CHARS = 300
        const val TRUNCATED_SUFFIX = "\n…(resultado cortado; se precisar, consulte de novo com filtros)"
        private val json = Json { ignoreUnknownKeys = true }

        internal fun formatSearch(results: List<SearchResult>): String {
            if (results.isEmpty()) return "Nenhum resultado encontrado."
            return results.mapIndexed { i, r ->
                buildString {
                    append(i + 1).append(". ").append(r.title.ifEmpty { "(sem título)" })
                    r.date?.let { append(" (").append(it).append(")") }
                    if (r.snippet.isNotEmpty()) append(": ").append(r.snippet)
                    if (r.url.isNotEmpty()) append(" — ").append(r.url)
                }
            }.joinToString("\n")
        }
    }
}
