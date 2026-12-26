package com.tiago.androidassistant.agent

import com.tiago.androidassistant.data.AgentSettings
import com.tiago.androidassistant.data.AppSettings
import com.tiago.androidassistant.llm.ToolCall
import com.tiago.androidassistant.llm.ToolDefinition
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject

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

/**
 * Contexto de um turno com ferramentas. [unlockedForPending] = retomada do pedido pendente para o
 * qual o usuário acabou de desbloquear (ADR 0026): a ação sensível desse pedido dispensa a
 * confirmação por voz. Nunca vale para outro turno.
 */
data class AgentTurn(
    val mode: AgentMode,
    val baseUrl: String,
    val profile: AgentProfile,
    /** Configurações → Agente: escrita reversível também bloqueado (padrão: não). */
    val lockedReversibleWrites: Boolean = false,
    val unlockedForPending: Boolean = false,
) {
    val policy: PolicyContext
        get() = PolicyContext(mode, lockedReversibleWrites = lockedReversibleWrites, unlockedForPending = unlockedForPending)
}

/** Avaliação da guarda para um pedido, antes de executar (o controlador decide o fluxo). */
data class ToolAssessment(val info: ToolInfo, val decision: ToolDecision)

/**
 * Resultado de uma ferramenta, devolvido ao modelo como mensagem `tool`. [denied] = a guarda do
 * app recusou (não executou); [isError] = falhou ou foi recusada.
 */
data class ToolOutcome(
    val content: String,
    val isError: Boolean = false,
    val denied: Boolean = false,
)

/** Ferramentas do agente: o que oferecer ao modelo, como avaliar e como executar cada pedido. */
interface AgentTools {
    fun definitions(turn: AgentTurn): List<ToolDefinition>

    /**
     * O que a guarda faria com [call] no [turn]: executar, recusar, pedir desbloqueio (bloqueado)
     * ou pedir confirmação por voz (sensível desbloqueado). Padrão: a [ToolPolicy] sobre os
     * servidores e funções locais oferecidos.
     */
    fun assess(call: ToolCall, turn: AgentTurn): ToolAssessment = ToolGuard.assess(call, turn)

    /**
     * Executa [call]. A guarda é refeita aqui (defesa em profundidade): só executa o que
     * [assess] permite, ou o sensível com [confirmed] (o usuário disse "sim"). Nunca lança
     * (exceto cancelamento): falhas viram [ToolOutcome] de erro.
     */
    suspend fun run(call: ToolCall, turn: AgentTurn, confirmed: Boolean = false): ToolOutcome

    companion object {
        /** Sem ferramentas (testes e builds que não as usam). */
        val None: AgentTools = object : AgentTools {
            override fun definitions(turn: AgentTurn): List<ToolDefinition> = emptyList()
            override suspend fun run(call: ToolCall, turn: AgentTurn, confirmed: Boolean): ToolOutcome =
                ToolOutcome(ToolMessages.UNAVAILABLE, isError = true, denied = true)
        }
    }
}

/** Classificação + decisão da [ToolPolicy] para um pedido do modelo no turno. */
object ToolGuard {
    private val json = Json { ignoreUnknownKeys = true }

    fun assess(call: ToolCall, turn: AgentTurn): ToolAssessment {
        val profile = turn.profile
        val servers = if (profile.toolsEnabled) profile.mcpServers else emptyList()
        val arguments = parseArguments(call.arguments)
        val info = ToolPolicy.classify(call.name, servers, ToolRegistry.localTools(turn), arguments)
        return ToolAssessment(info, ToolPolicy.decide(info, turn.policy, arguments))
    }

    /** `{}` para vazio; `null` se não for um objeto JSON. */
    fun parseArguments(raw: String): JsonObject? {
        val text = raw.trim().ifEmpty { "{}" }
        return try {
            json.parseToJsonElement(text) as? JsonObject
        } catch (e: SerializationException) {
            null
        }
    }
}
