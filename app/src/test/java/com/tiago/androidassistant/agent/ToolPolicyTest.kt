package com.tiago.androidassistant.agent

import com.tiago.androidassistant.data.AgentProfileSettings
import com.tiago.androidassistant.data.AgentSettings
import com.tiago.androidassistant.data.AppSettings
import com.tiago.androidassistant.llm.ToolDefinition
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Guarda do app por modo, registro do request e perfis (ADR 0024). */
class ToolPolicyTest {

    private val servers = listOf("ha", "ha_leitura")
    private val local = setOf(ToolRegistry.WEB_SEARCH)

    @Test
    fun `classifica nomes do LiteLLM pelo prefixo do servidor mais longo`() {
        val read = ToolPolicy.classify("ha_leitura-homeassistant__GetLiveContext", servers, local)
        assertEquals(ToolTarget.Mcp("ha_leitura", "homeassistant__GetLiveContext"), read.target)
        assertEquals(ToolRisk.READ, read.risk)
        assertEquals(ToolRisk.READ, ToolPolicy.classify("ha-llm__GetDateTime", servers, local).risk)
        assertEquals(ToolRisk.WRITE_REVERSIBLE, ToolPolicy.classify("ha-homeassistant__HassTurnOn", servers, local).risk)
        assertEquals(ToolRisk.SENSITIVE, ToolPolicy.classify("ha-script__limpar_a_casa", servers, local).risk)
        assertEquals(ToolRisk.SENSITIVE, ToolPolicy.classify("ha-assist_satellite__broadcast", servers, local).risk)
        assertEquals(ToolRisk.READ_PRIVATE, ToolPolicy.classify("ha-todo_get_items", servers, local).risk)
        assertEquals(ToolTarget.Local(ToolRegistry.WEB_SEARCH), ToolPolicy.classify("buscar_web", servers, local).target)
    }

    @Test
    fun `desconhecida ou de servidor nao oferecido conta como sensivel e e recusada`() {
        val other = ToolPolicy.classify("outro-GetLiveContext", servers, local)
        assertEquals(ToolTarget.Unknown, other.target)
        assertEquals(ToolRisk.SENSITIVE, other.risk)
        assertEquals(ToolTarget.Unknown, ToolPolicy.classify("ha-", servers, local).target)
        assertEquals(ToolTarget.Unknown, ToolPolicy.classify("buscar_web", servers, emptySet()).target)
        for (mode in AgentMode.entries) {
            assertEquals(ToolDecision.Deny(ToolMessages.UNKNOWN_TOOL), ToolPolicy.decide(other, mode))
        }
    }

    @Test
    fun `bloqueado so executa leitura e recusa escrita, sensivel e leitura privada`() {
        fun decide(name: String) = ToolPolicy.decide(ToolPolicy.classify(name, servers, local), AgentMode.LOCKED)
        assertEquals(ToolDecision.Allow, decide("ha-homeassistant__GetLiveContext"))
        assertEquals(ToolDecision.Allow, decide("ha-llm__GetDateTime"))
        assertEquals(ToolDecision.Allow, decide("buscar_web"))
        assertEquals(ToolDecision.Deny(ToolMessages.DENIED_NOT_YET), decide("ha-homeassistant__HassTurnOff"))
        assertEquals(ToolDecision.Deny(ToolMessages.DENIED_NOT_YET), decide("ha-script__limpar_a_casa"))
        assertEquals(ToolDecision.Deny(ToolMessages.DENIED_LOCKED), decide("ha-todo_get_items"))
    }

    @Test
    fun `desbloqueado na fase 2 libera leituras mas ainda recusa escrita`() {
        fun decide(name: String) = ToolPolicy.decide(ToolPolicy.classify(name, servers, local), AgentMode.UNLOCKED)
        assertEquals(ToolDecision.Allow, decide("ha-homeassistant__GetLiveContext"))
        assertEquals(ToolDecision.Allow, decide("ha-todo_get_items"))
        assertEquals(ToolDecision.Deny(ToolMessages.DENIED_NOT_YET), decide("ha-homeassistant__HassLightSet"))
        assertEquals(ToolDecision.Deny(ToolMessages.DENIED_NOT_YET), decide("ha-script__garagem"))
    }

    @Test
    fun `allowed_tools do request tem so leituras em todas as grafias`() {
        val locked = ToolPolicy.allowedToolNames("ha", AgentMode.LOCKED)
        assertTrue("GetLiveContext" in locked)
        assertTrue("homeassistant__GetLiveContext" in locked)
        assertTrue("ha-homeassistant__GetLiveContext" in locked)
        assertTrue("ha-llm__GetDateTime" in locked)
        assertFalse(locked.any { "HassTurn" in it || "todo" in it || "script" in it })
        val unlocked = ToolPolicy.allowedToolNames("ha", AgentMode.UNLOCKED)
        assertTrue("ha-todo_get_items" in unlocked)
        assertFalse(unlocked.any { "HassTurn" in it })
    }

    @Test
    fun `registro oferece MCP do perfil filtrado e a busca so quando ligada`() {
        val profile = AgentProfile("leve", "k", listOf("ha"), webSearch = true, toolsEnabled = true)
        val defs = ToolRegistry.definitions(AgentTurn(AgentMode.LOCKED, "https://x", profile))
        val mcp = defs.filterIsInstance<ToolDefinition.Mcp>().single()
        assertEquals("ha", mcp.serverLabel)
        assertEquals("litellm_proxy/mcp/ha", mcp.serverUrl)
        assertEquals("always", mcp.requireApproval)
        assertEquals(ToolPolicy.allowedToolNames("ha", AgentMode.LOCKED), mcp.allowedTools)
        assertEquals(ToolRegistry.WEB_SEARCH, defs.filterIsInstance<ToolDefinition.Function>().single().name)

        val noSearch = ToolRegistry.definitions(AgentTurn(AgentMode.LOCKED, "https://x", profile.copy(webSearch = false, mcpServers = emptyList())))
        assertTrue(noSearch.isEmpty())
        val off = ToolRegistry.definitions(AgentTurn(AgentMode.UNLOCKED, "https://x", profile.copy(toolsEnabled = false)))
        assertTrue(off.isEmpty())
    }

    @Test
    fun `modo padrao usa uma chave e escolhe o alias pelo estado`() {
        val settings = AppSettings(baseUrl = "https://x", model = "medio", apiKey = "lume-padrao")
        val locked = AgentProfiles.resolve(settings, AgentMode.LOCKED)
        val unlocked = AgentProfiles.resolve(settings, AgentMode.UNLOCKED)
        assertEquals(AgentProfile("leve", "lume-padrao", listOf("ha"), webSearch = true, toolsEnabled = true), locked)
        assertEquals(AgentProfile("medio", "lume-padrao", listOf("ha"), webSearch = true, toolsEnabled = true), unlocked)
    }

    @Test
    fun `perfis separados usam alias, chave e servidores do perfil, com reserva na Conexao`() {
        val settings = AppSettings(
            baseUrl = "https://x",
            model = "medio",
            apiKey = "lume-padrao",
            agent = AgentSettings(
                separateProfiles = true,
                lockedProfile = AgentProfileSettings("leve", "lume-bloqueado", listOf("ha_leitura")),
                unlockedProfile = AgentProfileSettings("", "", listOf("ha")),
            ),
        )
        assertEquals(
            AgentProfile("leve", "lume-bloqueado", listOf("ha_leitura"), webSearch = true, toolsEnabled = true),
            AgentProfiles.resolve(settings, AgentMode.LOCKED),
        )
        assertEquals(
            AgentProfile("medio", "lume-padrao", listOf("ha"), webSearch = true, toolsEnabled = true),
            AgentProfiles.resolve(settings, AgentMode.UNLOCKED),
        )
    }

    @Test
    fun `ferramentas desligadas voltam ao modelo e chave da Conexao sem ferramentas`() {
        val settings = AppSettings(baseUrl = "https://x", model = "gpt", apiKey = "k", agent = AgentSettings(enabled = false))
        for (mode in AgentMode.entries) {
            assertEquals(AgentProfile("gpt", "k", emptyList(), webSearch = false, toolsEnabled = false), AgentProfiles.resolve(settings, mode))
        }
    }

    @Test
    fun `lista de servidores aceita virgula, espaco e repeticao`() {
        assertEquals(listOf("ha", "ha_leitura"), AgentSettings.parseServers(" ha, ha_leitura ;ha  "))
        assertTrue(AgentSettings.parseServers("  ").isEmpty())
        assertEquals("ha, ha_leitura", AgentSettings.formatServers(listOf("ha", "ha_leitura")))
    }
}
