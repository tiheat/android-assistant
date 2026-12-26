package com.tiago.androidassistant.agent

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import java.text.Normalizer

/**
 * Nível de risco de uma ferramenta (plano "ferramentas, MCP e modo bloqueado"; ADRs 0024 e 0026).
 * Desconhecida conta como [SENSITIVE].
 */
enum class ToolRisk {
    /** Estados, busca, data/hora: livre nos dois modos. */
    READ,

    /** Leitura de dados pessoais (agenda, listas): só desbloqueado (bloqueado pede desbloqueio). */
    READ_PRIVATE,

    /** Ligar/desligar, luz, clima, mídia, aspirador, timers, listas: executa desbloqueado. */
    WRITE_REVERSIBLE,

    /**
     * Scripts, fechadura, garagem/portão, alarme, câmeras, automações, avisos a terceiros, apagar
     * ou cancelar, e qualquer ferramenta desconhecida: só desbloqueado e com confirmação por voz
     * (dispensada no pedido pendente para o qual o usuário desbloqueou).
     */
    SENSITIVE,
}

/** De onde vem a ferramenta pedida pelo modelo. */
sealed interface ToolTarget {
    /** Ferramenta de um servidor MCP do LiteLLM: [tool] é o nome sem o prefixo `<servidor>-`. */
    data class Mcp(val server: String, val tool: String) : ToolTarget

    /** Função local do app (ex.: [ToolRegistry.WEB_SEARCH], [ToolRegistry.REQUEST_UNLOCK]). */
    data class Local(val name: String) : ToolTarget

    /** Nome que não bate com nada oferecido no turno. */
    data object Unknown : ToolTarget
}

data class ToolInfo(val name: String, val target: ToolTarget, val risk: ToolRisk)

sealed interface ToolDecision {
    data object Allow : ToolDecision

    /** Recusada pela guarda do app; [message] vai ao modelo como resultado de erro. */
    data class Deny(val message: String) : ToolDecision

    /**
     * Não pode com o celular bloqueado: o turno vira o fluxo de desbloqueio (Fase 3). [reason] é o
     * complemento de "Preciso que você desbloqueie o celular para …".
     */
    data class RequireUnlock(val reason: String) : ToolDecision

    /** Sensível desbloqueado: só depois do "sim" por voz (Fase 4). [action] completa a pergunta. */
    data class RequireConfirmation(val action: String) : ToolDecision
}

/**
 * Regras do turno que a guarda aplica. [unlockedForPending] = este turno é a retomada do pedido
 * pendente para o qual o usuário acabou de desbloquear (o desbloqueio vale como confirmação).
 */
data class PolicyContext(
    val mode: AgentMode,
    /** Configurações → Agente: escrita reversível também com o celular bloqueado (padrão: não). */
    val lockedReversibleWrites: Boolean = false,
    val unlockedForPending: Boolean = false,
)

/**
 * Guarda do app, aplicada **sempre** (no modo padrão e com perfis separados): filtra o que vai no
 * request e decide na execução.
 *
 * - Bloqueado: [ToolRisk.READ] executa; o resto pede desbloqueio (escrita reversível só com o
 *   ajuste [PolicyContext.lockedReversibleWrites]).
 * - Desbloqueado: leitura (inclui privada) e escrita reversível executam; sensível pede
 *   confirmação por voz, salvo no pedido pendente desbloqueado.
 * - Nome fora do que foi oferecido no turno: recusado.
 *
 * O risco das intents do Home Assistant considera também os **argumentos** (domínio, classe do
 * aparelho, nome e área): `HassTurnOn` numa fechadura, num portão ou num script sobe para
 * [ToolRisk.SENSITIVE]. Scripts expostos aparecem no MCP só com nome e descrição (sem o label do
 * HA), então todo script é sensível.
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
        "HassClimateGetTemperature",
        "HassTimerStatus",
        "HassNevermind",
    )

    /** Leituras privadas conhecidas (agenda e listas). */
    val PRIVATE_READ_TOOLS: Set<String> = setOf("calendar_get_events", "todo_get_items")

    /**
     * Intents do Assist que mudam algo e se desfazem (sem argumento sensível). Intent `Hass*` fora
     * desta lista conta como desconhecida (sensível).
     */
    val REVERSIBLE_TOOLS: Set<String> = setOf(
        "HassTurnOn",
        "HassTurnOff",
        "HassToggle",
        "HassLightSet",
        "HassClimateSetTemperature",
        "HassSetPosition",
        "HassFanSetSpeed",
        "HassMediaPause",
        "HassMediaUnpause",
        "HassMediaNext",
        "HassMediaPrevious",
        "HassSetVolume",
        "HassSetVolumeRelative",
        "HassMediaSearchAndPlay",
        "HassVacuumStart",
        "HassVacuumReturnToBase",
        "HassLawnMowerStartMowing",
        "HassLawnMowerDock",
        "HassListAddItem",
        "HassListCompleteItem",
        "HassShoppingListAddItem",
        "HassStartTimer",
        "HassIncreaseTimer",
        "HassDecreaseTimer",
        "HassPauseTimer",
        "HassUnpauseTimer",
    )

    /** Intents sensíveis por natureza: aviso para a casa toda e cancelar timers. */
    val SENSITIVE_TOOLS: Set<String> = setOf("HassBroadcast", "HassCancelTimer", "HassCancelAllTimers")

    /** Domínios do HA que tornam uma intent sensível (fechadura, alarme, câmera, automação, script…). */
    val SENSITIVE_DOMAINS: Set<String> = setOf("lock", "alarm_control_panel", "camera", "automation", "script", "siren")

    /** Classes de aparelho (`device_class`) sensíveis: portas, portões e garagem. */
    val SENSITIVE_DEVICE_CLASSES: Set<String> = setOf("garage", "garage_door", "gate", "door", "lock")

    /**
     * Palavras (sem acento, minúsculas) no nome/área pedidos que tornam a ação sensível. Falso
     * positivo só custa uma pergunta de confirmação.
     */
    val SENSITIVE_WORDS: List<String> = listOf(
        "garagem", "portao", "porta", "fechadura", "tranca", "trinco", "alarme", "camera", "gravacao",
        "sirene", "cofre", "automacao", "seguranca",
    )

    /** Namespaces que o HA usa no MCP (`homeassistant__GetLiveContext`, `llm__GetDateTime`). */
    val HA_NAMESPACES: List<String> = listOf("homeassistant", "llm")

    private const val NAMESPACE_SEPARATOR = "__"

    /** Nome sem namespace: `homeassistant__GetLiveContext` → `GetLiveContext`. */
    fun baseName(tool: String): String = tool.substringAfterLast(NAMESPACE_SEPARATOR)

    /** Risco de uma ferramenta MCP pelo nome e, nas intents de escrita, pelos [arguments]. */
    fun riskOfMcp(tool: String, arguments: JsonObject? = null): ToolRisk {
        val base = baseName(tool)
        return when {
            base in READ_TOOLS || base.startsWith("HassGet") -> ToolRisk.READ
            base in PRIVATE_READ_TOOLS -> ToolRisk.READ_PRIVATE
            base in SENSITIVE_TOOLS -> ToolRisk.SENSITIVE
            base in REVERSIBLE_TOOLS -> if (hasSensitiveTarget(arguments)) ToolRisk.SENSITIVE else ToolRisk.WRITE_REVERSIBLE
            // Scripts expostos, intents novas, outros servidores: desconhecida = sensível.
            else -> ToolRisk.SENSITIVE
        }
    }

    /** Domínio, classe ou nome/área sensíveis nos argumentos de uma intent. */
    fun hasSensitiveTarget(arguments: JsonObject?): Boolean {
        if (arguments == null) return false
        val domains = strings(arguments["domain"]).map { it.lowercase() }
        if (domains.any { it in SENSITIVE_DOMAINS }) return true
        val classes = strings(arguments["device_class"]).map { it.lowercase() }
        if (classes.any { it in SENSITIVE_DEVICE_CLASSES }) return true
        val names = listOf("name", "area", "floor").flatMap { strings(arguments[it]) }.map(::normalize)
        return names.any { text -> SENSITIVE_WORDS.any { word -> text.contains(word) } }
    }

    /** Riscos que executam sem pergunta no modo (desbloqueado, o sensível ainda pede o "sim"). */
    fun allowedRisks(mode: AgentMode, lockedReversibleWrites: Boolean = false): Set<ToolRisk> = when (mode) {
        AgentMode.LOCKED -> if (lockedReversibleWrites) setOf(ToolRisk.READ, ToolRisk.WRITE_REVERSIBLE) else setOf(ToolRisk.READ)
        AgentMode.UNLOCKED -> setOf(ToolRisk.READ, ToolRisk.READ_PRIVATE, ToolRisk.WRITE_REVERSIBLE)
    }

    /**
     * Identifica o pedido [name] do modelo: função local conhecida, `<servidor>-<ferramenta>` de
     * um dos [servers] do turno (o rótulo mais longo vence) ou desconhecida.
     */
    fun classify(name: String, servers: List<String>, localTools: Set<String>, arguments: JsonObject? = null): ToolInfo {
        val trimmed = name.trim()
        if (trimmed in localTools) return ToolInfo(trimmed, ToolTarget.Local(trimmed), ToolRisk.READ)
        val server = servers.filter { trimmed.startsWith("$it-") && trimmed.length > it.length + 1 }.maxByOrNull { it.length }
            ?: return ToolInfo(trimmed, ToolTarget.Unknown, ToolRisk.SENSITIVE)
        val tool = trimmed.removePrefix("$server-")
        return ToolInfo(trimmed, ToolTarget.Mcp(server, tool), riskOfMcp(tool, arguments))
    }

    /**
     * Decisão da guarda para um pedido já classificado. [arguments] servem para montar o motivo
     * do desbloqueio e a pergunta de confirmação (nunca para executar depois de outro turno).
     */
    fun decide(info: ToolInfo, context: PolicyContext, arguments: JsonObject? = null): ToolDecision {
        val target = info.target
        if (target == ToolTarget.Unknown) return ToolDecision.Deny(ToolMessages.UNKNOWN_TOOL)
        if (target is ToolTarget.Local && target.name == ToolRegistry.REQUEST_UNLOCK) {
            // Só é oferecida bloqueado; pedida desbloqueada não tem o que desbloquear.
            return if (context.mode == AgentMode.LOCKED) {
                ToolDecision.RequireUnlock(unlockReason(arguments))
            } else {
                ToolDecision.Deny(ToolMessages.ALREADY_UNLOCKED)
            }
        }
        if (info.risk in allowedRisks(context.mode, context.lockedReversibleWrites)) return ToolDecision.Allow
        if (context.mode == AgentMode.LOCKED) {
            // "Não permitido no modo bloqueado ▶ trata como solicitar_desbloqueio" (plano, Fase 3).
            return ToolDecision.RequireUnlock(describe(info, arguments))
        }
        // Desbloqueado só sobra o sensível.
        return if (context.unlockedForPending) ToolDecision.Allow else ToolDecision.RequireConfirmation(describe(info, arguments))
    }

    /**
     * Nomes para o `allowed_tools` do servidor MCP no request: com o celular bloqueado, as
     * leituras (e, com o ajuste, as intents reversíveis) em todas as grafias que o LiteLLM pode
     * comparar (sem namespace, com namespace do HA e com o prefixo `<servidor>-`). Desbloqueado
     * devolve vazio = sem filtro (scripts expostos têm nomes livres); a guarda decide na execução.
     */
    fun allowedToolNames(server: String, mode: AgentMode, lockedReversibleWrites: Boolean = false): List<String> {
        if (mode == AgentMode.UNLOCKED) return emptyList()
        val bases = buildList {
            addAll(READ_TOOLS)
            if (lockedReversibleWrites) addAll(REVERSIBLE_TOOLS)
        }
        return bases.flatMap { base ->
            val namespaced = HA_NAMESPACES.map { "$it$NAMESPACE_SEPARATOR$base" }
            listOf(base) + namespaced + (listOf(base) + namespaced).map { "$server-$it" }
        }.distinct()
    }

    // ------------------------------------------------------------ frases faladas

    /**
     * Ação no infinitivo, para "Preciso que você desbloqueie o celular para …" e "Posso …?". Nomes vindos do modelo são limpos (só letras, números e espaços) e cortados.
     */
    fun describe(info: ToolInfo, arguments: JsonObject?): String {
        val target = info.target
        if (target is ToolTarget.Local) {
            return when (target.name) {
                ToolRegistry.WEB_SEARCH -> "pesquisar na web"
                else -> "usar ${spokenName(target.name)}"
            }
        }
        val tool = (target as? ToolTarget.Mcp)?.tool ?: info.name
        val base = baseName(tool)
        val what = targetPhrase(arguments)
        val domains = strings(arguments?.get("domain")).map { it.lowercase() }
        val classes = strings(arguments?.get("device_class")).map { it.lowercase() }
        val opens = domains.any { it == "cover" || it == "valve" } || classes.any { it in SENSITIVE_DEVICE_CLASSES && it != "lock" }
        val lock = domains.contains("lock") || classes.contains("lock")
        val verb = when (base) {
            "HassTurnOn" -> when {
                lock -> "trancar"
                opens -> "abrir"
                domains.contains("script") -> "executar"
                else -> "ligar"
            }
            "HassTurnOff" -> when {
                lock -> "destrancar"
                opens -> "fechar"
                else -> "desligar"
            }
            "HassToggle" -> "alternar"
            "HassLightSet" -> "ajustar a luz de"
            "HassClimateSetTemperature" -> "ajustar a temperatura de"
            "HassSetPosition" -> "mudar a posição de"
            "HassFanSetSpeed" -> "ajustar a velocidade de"
            "HassBroadcast" -> return "enviar um aviso pela casa"
            "HassCancelTimer" -> return "cancelar o timer"
            "HassCancelAllTimers" -> return "cancelar todos os timers"
            "calendar_get_events" -> return "consultar a sua agenda"
            "todo_get_items" -> return "consultar as suas listas"
            "HassListAddItem", "HassShoppingListAddItem" -> return "adicionar um item à lista"
            "HassListCompleteItem" -> return "marcar um item da lista"
            "HassVacuumStart" -> return "ligar o aspirador"
            "HassVacuumReturnToBase" -> return "mandar o aspirador para a base"
            else -> if (base.startsWith("HassMedia") || base.startsWith("HassSetVolume")) {
                return "controlar a mídia" + (what?.let { " de $it" } ?: "")
            } else if (base.contains("Timer")) {
                return "mexer no timer"
            } else if (base.startsWith("Hass")) {
                "fazer a ação em"
            } else {
                // Script exposto ou ferramenta de outro servidor: o nome é o que o usuário conhece.
                return "executar o comando ${spokenName(base)}"
            }
        }
        return "$verb ${what ?: "o que você pediu"}"
    }

    /**
     * Descrição curta de uma ação para o cartão da conversa (issue #80): a mesma frase de [describe]
     * (usada na confirmação e no desbloqueio), com as leituras em verbos próprios e a inicial
     * maiúscula. Nunca leva o JSON, a consulta da busca, o resultado ou o nome cru da ferramenta;
     * nomes vindos do modelo passam pela mesma limpeza/corte de [describe].
     */
    fun actionLabel(info: ToolInfo, arguments: JsonObject?): String {
        val target = info.target
        val label = when {
            target is ToolTarget.Local && target.name == ToolRegistry.REQUEST_UNLOCK -> "pedir o desbloqueio do celular"
            target == ToolTarget.Unknown -> "usar uma ferramenta não oferecida"
            target is ToolTarget.Mcp -> readLabel(baseName(target.tool), arguments) ?: describe(info, arguments)
            else -> describe(info, arguments)
        }
        return label.replaceFirstChar { it.titlecase() }
    }

    private fun readLabel(base: String, arguments: JsonObject?): String? {
        val what = targetPhrase(arguments)
        return when (base) {
            "GetLiveContext" -> "consultar a casa"
            "GetDateTime", "HassGetCurrentDate", "HassGetCurrentTime" -> "ver data e hora"
            "HassGetWeather" -> "consultar a previsão do tempo"
            "HassClimateGetTemperature" -> "consultar a temperatura" + (what?.let { " de $it" } ?: "")
            "HassTimerStatus" -> "ver os timers"
            "HassNevermind" -> "deixar o pedido de lado"
            else -> if (base.startsWith("HassGet")) "consultar " + (what ?: "a casa") else null
        }
    }

    /** Pergunta falada antes de executar as ações sensíveis da volta. */
    fun confirmationQuestion(actions: List<String>): String {
        val list = actions.distinct().let { all ->
            if (all.size <= 1) all.firstOrNull().orEmpty() else all.dropLast(1).joinToString(", ") + " e " + all.last()
        }
        // "sim ou não" na própria pergunta: se o eco do alto-falante for transcrito, tem as duas
        // palavras e conta como ambíguo (= não).
        return "Posso $list? Diga sim ou não."
    }

    /** "Preciso que você desbloqueie o celular para …" com o motivo limpo (ou genérico). */
    fun unlockPhrase(reason: String): String = "Preciso que você desbloqueie o celular para ${reason.ifBlank { GENERIC_REASON }}."

    private const val GENERIC_REASON = "continuar este pedido"
    private const val MAX_SPOKEN_CHARS = 80

    /** Motivo de `solicitar_desbloqueio` (vindo do modelo), limpo para a fala. */
    fun unlockReason(arguments: JsonObject?): String {
        val raw = listOf(ToolRegistry.REQUEST_UNLOCK_REASON, "reason", ToolRegistry.REQUEST_UNLOCK_REQUEST)
            .firstNotNullOfOrNull { key -> (arguments?.get(key) as? JsonPrimitive)?.contentOrNull?.takeIf { it.isNotBlank() } }
            ?: return GENERIC_REASON
        val cleaned = clean(raw).removePrefix("para ").removePrefix("Para ").trim()
        return cleaned.ifEmpty { GENERIC_REASON }
    }

    private fun targetPhrase(arguments: JsonObject?): String? {
        val name = strings(arguments?.get("name")).firstOrNull()?.let(::clean)?.takeIf { it.isNotEmpty() }
        val area = strings(arguments?.get("area")).firstOrNull()?.let(::clean)?.takeIf { it.isNotEmpty() }
        return when {
            name != null && area != null -> "$name em $area"
            name != null -> name
            area != null -> "tudo em $area"
            else -> null
        }
    }

    private fun spokenName(raw: String): String =
        clean(raw.removePrefix("script.").replace('_', ' ').replace('-', ' ')).ifEmpty { "a ferramenta" }

    /** Só letras, números, espaço e hífen; espaços colapsados; até [MAX_SPOKEN_CHARS]. */
    private fun clean(raw: String): String =
        raw.filter { it.isLetterOrDigit() || it == ' ' || it == '-' }
            .replace(Regex("\\s+"), " ")
            .trim()
            .take(MAX_SPOKEN_CHARS)
            .trim()

    private fun strings(element: JsonElement?): List<String> = when (element) {
        is JsonPrimitive -> listOfNotNull(element.contentOrNull)
        is JsonArray -> element.mapNotNull { (it as? JsonPrimitive)?.contentOrNull }
        else -> emptyList()
    }

    internal fun normalize(text: String): String =
        Normalizer.normalize(text.lowercase(), Normalizer.Form.NFD).replace(Regex("\\p{M}+"), "")
}

/** Textos devolvidos ao modelo como resultado de ferramenta (o modelo fala ao usuário). */
object ToolMessages {
    const val UNKNOWN_TOOL =
        "Recusado pelo app: ferramenta desconhecida ou não oferecida neste momento. Não tente de novo; responda sem ela."
    const val ALREADY_UNLOCKED =
        "O celular já está desbloqueado; não é preciso pedir desbloqueio. Siga com as outras ferramentas."
    const val DENIED_LOCKED =
        "Recusado pelo app: o celular está bloqueado. Não tente de novo; chame solicitar_desbloqueio se o pedido precisar disso."
    const val DENIED_UNCONFIRMED =
        "Recusado pelo app: a ação sensível não foi confirmada pelo usuário. Não tente de novo."
    const val UNAVAILABLE = "Ferramenta indisponível neste aparelho. Responda sem ela."
    const val TIMEOUT = "A ferramenta demorou demais e foi interrompida. Diga ao usuário que não conseguiu consultar agora."
    const val INVALID_ARGUMENTS = "Argumentos inválidos (JSON esperado). Corrija os argumentos ou responda sem a ferramenta."
}
