package com.tiago.androidassistant.agent

import com.tiago.androidassistant.data.AgentSettings
import com.tiago.androidassistant.data.AppSettings
import com.tiago.androidassistant.llm.ToolCall
import com.tiago.androidassistant.llm.ToolDefinition

/** Estado do aparelho que define o que o agente pode fazer no turno (ADR 0024). */
enum class AgentMode { LOCKED, UNLOCKED }

/**
 * Perfil efetivo de um turno: alias do modelo, chave e servidores MCP. Vem de [AgentProfiles];
 * a política do app ([ToolPolicy]) vale por cima de qualquer perfil.
 */
data class AgentProfile(
    val model: String,
    val apiKey: String,
    val mcpServers: List<String>,
    val webSearch: Boolean,
    /** Ferramentas ligadas nas Configurações (desligado = turno só texto, como antes). */
    val toolsEnabled: Boolean,
)

object AgentProfiles {
    /**
     * Padrão: chave da Conexão; bloqueado usa [AgentSettings.lockedModel] (`leve`), desbloqueado
     * o modelo da Conexão (`medio`). Perfis separados: alias/chave/servidores do perfil do
     * estado; alias vazio cai no padrão do estado e chave vazia na da Conexão. Ferramentas
     * desligadas: modelo e chave da Conexão, sem MCP nem busca.
     */
    fun resolve(settings: AppSettings, mode: AgentMode): AgentProfile {
        val agent = settings.agent
        if (!agent.enabled) {
            return AgentProfile(settings.model.trim(), settings.apiKey, emptyList(), webSearch = false, toolsEnabled = false)
        }
        if (agent.separateProfiles) {
            val profile = if (mode == AgentMode.LOCKED) agent.lockedProfile else agent.unlockedProfile
            val fallbackModel = if (mode == AgentMode.LOCKED) agent.lockedModel else settings.model
            return AgentProfile(
                model = profile.model.trim().ifEmpty { fallbackModel.trim() },
                apiKey = profile.apiKey.ifEmpty { settings.apiKey },
                mcpServers = profile.mcpServers,
                webSearch = agent.webSearch,
                toolsEnabled = true,
            )
        }
        val model = if (mode == AgentMode.LOCKED) agent.lockedModel.trim().ifEmpty { settings.model.trim() } else settings.model.trim()
        return AgentProfile(model, settings.apiKey, agent.mcpServers, agent.webSearch, toolsEnabled = true)
    }
}

/** Contexto de um turno com ferramentas. */
data class AgentTurn(
    val mode: AgentMode,
    val baseUrl: String,
    val profile: AgentProfile,
)

/**
 * Resultado de uma ferramenta, devolvido ao modelo como mensagem `tool`. [denied] = a guarda do
 * app recusou (não executou); [isError] = falhou ou foi recusada.
 */
data class ToolOutcome(
    val content: String,
    val isError: Boolean = false,
    val denied: Boolean = false,
)

/** Ferramentas do agente: o que oferecer ao modelo e como executar cada pedido. */
interface AgentTools {
    fun definitions(turn: AgentTurn): List<ToolDefinition>

    /** Nunca lança (exceto cancelamento): falhas viram [ToolOutcome] de erro. */
    suspend fun run(call: ToolCall, turn: AgentTurn): ToolOutcome

    companion object {
        /** Sem ferramentas (testes e builds que não as usam). */
        val None: AgentTools = object : AgentTools {
            override fun definitions(turn: AgentTurn): List<ToolDefinition> = emptyList()
            override suspend fun run(call: ToolCall, turn: AgentTurn): ToolOutcome =
                ToolOutcome(ToolMessages.UNAVAILABLE, isError = true, denied = true)
        }
    }
}
