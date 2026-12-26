package com.tiago.androidassistant.llm

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.add
import kotlinx.serialization.json.addJsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.putJsonObject
import java.util.UUID

/**
 * Corpo de `POST /v1/chat/completions` (ADR 0024).
 *
 * Sempre leva `litellm_session_id` (o LiteLLM transforma no cabeçalho de sessão que alguns
 * provedores exigem), `cache: {"no-cache": true}` (o cache de respostas do servidor devolveria
 * "que horas são?" velho) e `stream_options.include_usage`. `tools` só vai quando há ferramentas.
 */
internal fun requestJson(
    config: LlmConfig,
    messages: List<ChatMessage>,
    tools: List<ToolDefinition>,
): JsonObject = buildJsonObject {
    put("model", config.model.trim())
    putJsonArray("messages") {
        val systemPrompt = config.systemPrompt?.trim().orEmpty()
        if (systemPrompt.isNotEmpty()) {
            addJsonObject {
                put("role", "system")
                put("content", systemPrompt)
            }
        }
        messages.forEach { add(messageJson(it)) }
    }
    put("stream", true)
    putJsonObject("stream_options") { put("include_usage", true) }
    put("litellm_session_id", config.sessionId?.takeIf { it.isNotBlank() } ?: UUID.randomUUID().toString())
    putJsonObject("cache") { put("no-cache", true) }
    if (tools.isNotEmpty()) {
        putJsonArray("tools") { tools.forEach { add(toolJson(it)) } }
    }
}

private fun messageJson(message: ChatMessage): JsonObject = buildJsonObject {
    put("role", message.role)
    if (message.toolCalls.isNotEmpty()) {
        // Pedido de ferramenta sem texto: `content` nulo é o formato aceito pela API.
        if (message.content.isNotEmpty()) put("content", message.content) else put("content", null as String?)
        putJsonArray("tool_calls") {
            message.toolCalls.forEach { call ->
                addJsonObject {
                    put("id", call.id)
                    put("type", "function")
                    putJsonObject("function") {
                        put("name", call.name)
                        put("arguments", call.arguments)
                    }
                }
            }
        }
    } else {
        put("content", message.content)
    }
    message.toolCallId?.let { put("tool_call_id", it) }
}

private fun toolJson(tool: ToolDefinition): JsonObject = when (tool) {
    is ToolDefinition.Function -> buildJsonObject {
        put("type", "function")
        putJsonObject("function") {
            put("name", tool.name)
            put("description", tool.description)
            put("parameters", tool.parameters)
        }
    }
    is ToolDefinition.Mcp -> buildJsonObject {
        put("type", "mcp")
        put("server_label", tool.serverLabel)
        put("server_url", tool.serverUrl)
        put("require_approval", tool.requireApproval)
        if (tool.allowedTools.isNotEmpty()) {
            putJsonArray("allowed_tools") { tool.allowedTools.forEach { add(JsonPrimitive(it)) } }
        }
    }
}

/** Pedaço de `delta.tool_calls` no SSE: `id`/`name` costumam vir só no 1º, `arguments` em partes. */
@Serializable
internal data class ToolCallDelta(
    val index: Int? = null,
    val id: String? = null,
    val type: String? = null,
    val function: FunctionDelta? = null,
)

@Serializable
internal data class FunctionDelta(
    val name: String? = null,
    val arguments: String? = null,
)

/**
 * Monta os [ToolCall] a partir dos pedaços do SSE, agrupando por `index` (sem `index`, pelo `id`
 * ou pela posição no chunk). Argumentos são concatenados; o nome só é concatenado quando chega em
 * partes diferentes (um gateway que repete o nome inteiro não o duplica).
 */
internal class ToolCallAssembler {
    private class Builder(var id: String = "", val name: StringBuilder = StringBuilder(), val args: StringBuilder = StringBuilder())

    private val builders = LinkedHashMap<Int, Builder>()

    fun isEmpty(): Boolean = builders.isEmpty()

    fun accept(piece: ToolCallDelta, position: Int) {
        val key = piece.index
            ?: piece.id?.takeIf { it.isNotBlank() }?.let { id -> builders.entries.firstOrNull { it.value.id == id }?.key }
            ?: if (piece.id.isNullOrBlank()) builders.keys.lastOrNull() ?: position else builders.size
        val builder = builders.getOrPut(key) { Builder() }
        piece.id?.takeIf { it.isNotBlank() && builder.id.isEmpty() }?.let { builder.id = it }
        piece.function?.name?.takeIf { it.isNotEmpty() }?.let { name ->
            if (builder.name.toString() != name) builder.name.append(name)
        }
        piece.function?.arguments?.let { builder.args.append(it) }
    }

    fun build(): List<ToolCall> = builders.entries.map { (key, b) ->
        ToolCall(
            id = b.id.ifEmpty { "call_$key" },
            name = b.name.toString().trim(),
            arguments = b.args.toString().trim().ifEmpty { "{}" },
        )
    }
}
