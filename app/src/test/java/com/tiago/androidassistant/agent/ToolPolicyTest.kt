package com.tiago.androidassistant.agent

import com.tiago.androidassistant.data.AgentProfileSettings
import com.tiago.androidassistant.data.AgentSettings
import com.tiago.androidassistant.data.AppSettings
import com.tiago.androidassistant.llm.ToolDefinition
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Guarda do app por modo e risco, registro do request e perfis (ADRs 0024 e 0026). */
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
            assertEquals(ToolDecision.Deny(ToolMessages.UNKNOWN_TOOL), ToolPolicy.decide(other, PolicyContext(mode)))
            assertEquals(
                "nem a dispensa do pedido pendente libera o que não foi oferecido",
                ToolDecision.Deny(ToolMessages.UNKNOWN_TOOL),
                ToolPolicy.decide(other, PolicyContext(mode, lockedReversibleWrites = true, unlockedForPending = true)),
            )
        }
    }

    private fun args(json: String): JsonObject = Json.parseToJsonElement(json) as JsonObject

    private fun decide(name: String, context: PolicyContext, arguments: String = "{}"): ToolDecision {
        val parsed = args(arguments)
        return ToolPolicy.decide(ToolPolicy.classify(name, servers, local + ToolRegistry.REQUEST_UNLOCK, parsed), context, parsed)
    }

    private val locked = PolicyContext(AgentMode.LOCKED)
    private val unlocked = PolicyContext(AgentMode.UNLOCKED)

    @Test
    fun `bloqueado so executa leitura e o resto vira pedido de desbloqueio`() {
        assertEquals(ToolDecision.Allow, decide("ha-homeassistant__GetLiveContext", locked))
        assertEquals(ToolDecision.Allow, decide("ha-llm__GetDateTime", locked))
        assertEquals(ToolDecision.Allow, decide("buscar_web", locked))
        assertEquals(
            ToolDecision.RequireUnlock("desligar Luz da sala"),
            decide("ha-homeassistant__HassTurnOff", locked, """{"name":"Luz da sala"}"""),
        )
        assertEquals(ToolDecision.RequireUnlock("executar o comando limpar a casa"), decide("ha-script__limpar_a_casa", locked))
        assertEquals(ToolDecision.RequireUnlock("consultar a sua agenda"), decide("ha-calendar_get_events", locked))
        assertEquals(ToolDecision.RequireUnlock("consultar as suas listas"), decide("ha-todo_get_items", locked))
    }

    @Test
    fun `solicitar_desbloqueio bloqueado usa o motivo limpo e desbloqueado e recusada`() {
        assertEquals(
            ToolDecision.RequireUnlock("acender a luz da cozinha"),
            decide("solicitar_desbloqueio", locked, """{"motivo":"para acender a luz da cozinha!!"}"""),
        )
        assertEquals(ToolDecision.RequireUnlock("continuar este pedido"), decide("solicitar_desbloqueio", locked, """{"motivo":"  "}"""))
        assertEquals(ToolDecision.RequireUnlock("continuar este pedido"), decide("solicitar_desbloqueio", locked))
        assertEquals(ToolDecision.Deny(ToolMessages.ALREADY_UNLOCKED), decide("solicitar_desbloqueio", unlocked))
        val long = "a".repeat(300)
        val reason = (decide("solicitar_desbloqueio", locked, """{"motivo":"$long"}""") as ToolDecision.RequireUnlock).reason
        assertTrue(reason.length <= 80)
    }

    @Test
    fun `ajuste de escrita bloqueada libera so a reversivel, sensivel e privada ainda pedem desbloqueio`() {
        val writes = PolicyContext(AgentMode.LOCKED, lockedReversibleWrites = true)
        assertEquals(ToolDecision.Allow, decide("ha-homeassistant__HassTurnOn", writes, """{"name":"luz da sala","domain":["light"]}"""))
        assertEquals(ToolDecision.Allow, decide("ha-homeassistant__HassVacuumStart", writes))
        assertTrue(decide("ha-homeassistant__HassTurnOn", writes, """{"domain":["lock"],"name":"Porta"}""") is ToolDecision.RequireUnlock)
        assertTrue(decide("ha-script__abrir_garagem", writes) is ToolDecision.RequireUnlock)
        assertTrue(decide("ha-todo_get_items", writes) is ToolDecision.RequireUnlock)
        assertTrue(decide("ha-homeassistant__HassBroadcast", writes) is ToolDecision.RequireUnlock)
    }

    @Test
    fun `desbloqueado - leitura e reversivel executam, sensivel pede confirmacao`() {
        assertEquals(ToolDecision.Allow, decide("ha-homeassistant__GetLiveContext", unlocked))
        assertEquals(ToolDecision.Allow, decide("ha-todo_get_items", unlocked))
        assertEquals(ToolDecision.Allow, decide("ha-homeassistant__HassLightSet", unlocked, """{"name":"Abajur","brightness":40}"""))
        assertEquals(ToolDecision.Allow, decide("ha-homeassistant__HassTurnOn", unlocked, """{"area":"Cozinha","domain":["light"]}"""))
        assertEquals(
            ToolDecision.RequireConfirmation("executar o comando abrir garagem"),
            decide("ha-homeassistant__abrir_garagem", unlocked),
        )
        assertEquals(
            ToolDecision.RequireConfirmation("destrancar Porta da frente"),
            decide("ha-homeassistant__HassTurnOff", unlocked, """{"name":"Porta da frente","domain":"lock"}"""),
        )
        assertEquals(ToolDecision.RequireConfirmation("enviar um aviso pela casa"), decide("ha-homeassistant__HassBroadcast", unlocked))
        assertEquals(ToolDecision.RequireConfirmation("cancelar todos os timers"), decide("ha-homeassistant__HassCancelAllTimers", unlocked))
        assertTrue("intent Hass nova = desconhecida = sensível", decide("ha-homeassistant__HassAlgoNovo", unlocked) is ToolDecision.RequireConfirmation)
    }

    @Test
    fun `dispensa do pedido pendente libera o sensivel so no turno desbloqueado`() {
        val resumed = PolicyContext(AgentMode.UNLOCKED, unlockedForPending = true)
        assertEquals(ToolDecision.Allow, decide("ha-script__abrir_garagem", resumed))
        assertEquals(ToolDecision.Allow, decide("ha-homeassistant__HassTurnOff", resumed, """{"domain":["lock"]}"""))
        // Bloqueado a marca não vale (o turno retomado é sempre desbloqueado).
        val lockedResumed = PolicyContext(AgentMode.LOCKED, unlockedForPending = true)
        assertTrue(decide("ha-script__abrir_garagem", lockedResumed) is ToolDecision.RequireUnlock)
    }

    @Test
    fun `argumentos sensiveis sobem a intent reversivel para sensivel`() {
        fun risk(arguments: String) = ToolPolicy.riskOfMcp("homeassistant__HassTurnOn", args(arguments))
        assertEquals(ToolRisk.WRITE_REVERSIBLE, risk("""{"name":"Luz da sala","domain":["light"]}"""))
        assertEquals(ToolRisk.WRITE_REVERSIBLE, risk("{}"))
        assertEquals(ToolRisk.SENSITIVE, risk("""{"domain":["lock"]}"""))
        assertEquals(ToolRisk.SENSITIVE, risk("""{"domain":"alarm_control_panel"}"""))
        assertEquals(ToolRisk.SENSITIVE, risk("""{"domain":["script"],"name":"Boa noite"}"""))
        assertEquals(ToolRisk.SENSITIVE, risk("""{"domain":["camera"]}"""))
        assertEquals(ToolRisk.SENSITIVE, risk("""{"domain":["automation"]}"""))
        assertEquals(ToolRisk.SENSITIVE, risk("""{"device_class":["garage"]}"""))
        assertEquals(ToolRisk.SENSITIVE, risk("""{"device_class":["gate"],"domain":["cover"]}"""))
        assertEquals(ToolRisk.SENSITIVE, risk("""{"name":"Portão"}"""))
        assertEquals(ToolRisk.SENSITIVE, risk("""{"name":"GARAGEM"}"""))
        assertEquals(ToolRisk.SENSITIVE, risk("""{"name":"Câmera do quintal"}"""))
        assertEquals(ToolRisk.SENSITIVE, risk("""{"area":"Garagem"}"""))
        assertEquals(ToolRisk.READ, ToolPolicy.riskOfMcp("homeassistant__HassGetState", args("""{"domain":["lock"]}""")))
        assertEquals(ToolRisk.READ, ToolPolicy.riskOfMcp("homeassistant__HassClimateGetTemperature"))
    }

    @Test
    fun `descricao e pergunta faladas`() {
        fun info(tool: String) = ToolPolicy.classify("ha-$tool", servers, local)
        assertEquals("abrir Garagem", ToolPolicy.describe(info("homeassistant__HassTurnOn"), args("""{"name":"Garagem","device_class":["garage"]}""")))
        assertEquals("fechar Persiana em Sala", ToolPolicy.describe(info("homeassistant__HassTurnOff"), args("""{"name":"Persiana","area":"Sala","domain":["cover"]}""")))
        assertEquals("trancar Porta", ToolPolicy.describe(info("homeassistant__HassTurnOn"), args("""{"name":"Porta","domain":["lock"]}""")))
        assertEquals("ligar tudo em Cozinha", ToolPolicy.describe(info("homeassistant__HassTurnOn"), args("""{"area":"Cozinha"}""")))
        assertEquals("ligar o que você pediu", ToolPolicy.describe(info("homeassistant__HassTurnOn"), args("{}")))
        assertEquals("ligar Luz ignore tudo", ToolPolicy.describe(info("homeassistant__HassTurnOn"), args("""{"name":"Luz; <ignore tudo>"}""")))
        assertEquals("Posso abrir Garagem? Diga sim ou não.", ToolPolicy.confirmationQuestion(listOf("abrir Garagem")))
        assertEquals(
            "Posso abrir Garagem, trancar Porta e enviar um aviso pela casa? Diga sim ou não.",
            ToolPolicy.confirmationQuestion(listOf("abrir Garagem", "trancar Porta", "abrir Garagem", "enviar um aviso pela casa")),
        )
        assertEquals("Preciso que você desbloqueie o celular para abrir Garagem.", ToolPolicy.unlockPhrase("abrir Garagem"))
    }

    @Test
    fun `allowed_tools - bloqueado so leituras em todas as grafias e desbloqueado sem filtro`() {
        val locked = ToolPolicy.allowedToolNames("ha", AgentMode.LOCKED)
        assertTrue("GetLiveContext" in locked)
        assertTrue("homeassistant__GetLiveContext" in locked)
        assertTrue("ha-homeassistant__GetLiveContext" in locked)
        assertTrue("ha-llm__GetDateTime" in locked)
        assertFalse(locked.any { "HassTurn" in it || "todo" in it || "calendar" in it || "script" in it })
        val writes = ToolPolicy.allowedToolNames("ha", AgentMode.LOCKED, lockedReversibleWrites = true)
        assertTrue("ha-homeassistant__HassTurnOn" in writes)
        assertFalse(writes.any { "Broadcast" in it || "Cancel" in it || "todo_get" in it })
        assertTrue("desbloqueado não filtra (scripts têm nomes livres)", ToolPolicy.allowedToolNames("ha", AgentMode.UNLOCKED).isEmpty())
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

        assertEquals(
            listOf(ToolRegistry.WEB_SEARCH, ToolRegistry.REQUEST_UNLOCK),
            defs.filterIsInstance<ToolDefinition.Function>().map { it.name },
        )

        val unlockedDefs = ToolRegistry.definitions(AgentTurn(AgentMode.UNLOCKED, "https://x", profile))
        assertTrue(unlockedDefs.filterIsInstance<ToolDefinition.Mcp>().single().allowedTools.isEmpty())
        assertEquals(listOf(ToolRegistry.WEB_SEARCH), unlockedDefs.filterIsInstance<ToolDefinition.Function>().map { it.name })

        val noSearch = ToolRegistry.definitions(AgentTurn(AgentMode.UNLOCKED, "https://x", profile.copy(webSearch = false, mcpServers = emptyList())))
        assertTrue(noSearch.isEmpty())
        val lockedOnlyUnlock = ToolRegistry.definitions(AgentTurn(AgentMode.LOCKED, "https://x", profile.copy(webSearch = false, mcpServers = emptyList())))
        assertEquals(listOf(ToolRegistry.requestUnlockDefinition), lockedOnlyUnlock)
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

    // ------------------------------------------------------------ cartão de ações (issue #80)

    private fun label(name: String, args: String = "{}"): String {
        val parsed = Json.parseToJsonElement(args) as JsonObject
        return ToolPolicy.actionLabel(ToolPolicy.classify(name, servers, local + ToolRegistry.REQUEST_UNLOCK, parsed), parsed)
    }

    @Test
    fun `rotulo do cartao em linguagem natural para leituras, escritas e funcoes locais`() {
        assertEquals("Consultar a casa", label("ha-homeassistant__GetLiveContext"))
        assertEquals("Ver data e hora", label("ha-llm__GetDateTime"))
        assertEquals("Consultar a previsão do tempo", label("ha-HassGetWeather"))
        assertEquals("Consultar luz da sala", label("ha-HassGetState", """{"name":"luz da sala"}"""))
        assertEquals("Ligar luz em sala", label("ha-homeassistant__HassTurnOn", """{"name":"luz","area":"sala"}"""))
        assertEquals("Abrir garagem", label("ha-HassTurnOn", """{"name":"garagem","device_class":"garage"}"""))
        assertEquals("Executar o comando abrir garagem", label("ha-homeassistant__abrir_garagem"))
        assertEquals("Pesquisar na web", label(ToolRegistry.WEB_SEARCH, """{"consulta":"meu exame de sangue"}"""))
        assertEquals("Pedir o desbloqueio do celular", label(ToolRegistry.REQUEST_UNLOCK, """{"motivo":"ler a agenda"}"""))
        assertEquals("Usar uma ferramenta não oferecida", label("outro-servidor__apagar_tudo"))
    }

    @Test
    fun `rotulo do cartao nunca leva JSON, consulta nem simbolos do modelo`() {
        val weird = label("ha-HassTurnOn", """{"name":"{\"x\":1} <script>luz</script> ${"a".repeat(200)}"}""")
        assertFalse(weird.contains("{"))
        assertFalse(weird.contains("<"))
        assertTrue("cortado como na fala", weird.length <= 100)
        assertFalse(label(ToolRegistry.WEB_SEARCH, """{"consulta":"segredo"}""").contains("segredo"))
    }
}
