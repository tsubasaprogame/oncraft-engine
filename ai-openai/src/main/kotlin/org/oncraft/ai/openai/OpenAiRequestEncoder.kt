package org.oncraft.ai.openai

import com.fasterxml.jackson.databind.JsonNode
import com.fasterxml.jackson.databind.ObjectMapper
import com.fasterxml.jackson.databind.node.ArrayNode
import org.oncraft.ai.AiMessage
import org.oncraft.ai.AiRequest
import org.oncraft.ai.AiRole
import org.oncraft.ai.AiToolCall
import org.oncraft.ai.AiToolDefinition

/**
 * Assistant tool-call history that [AiMessage] cannot carry.
 *
 * `:ai-core` messages preserve tool results and their ids, but not the assistant's original
 * `tool_calls` array. To replay a multi-turn tool conversation through the generic [AiRequest],
 * pass one entry per assistant message that requested tools. [assistantMessageIndex] is the
 * zero-based index in [AiRequest.messages]; that message must have [AiRole.ASSISTANT]. The adapter
 * emits the provider's `assistant.tool_calls` array at that position.
 *
 * This is deliberately a sidecar instead of a change to `:ai-core`; callers that only need a
 * single completion can omit it.
 */
data class OpenAiAssistantToolCalls(
    val assistantMessageIndex: Int,
    val toolCalls: List<AiToolCall>,
)

internal data class PreparedOpenAiRequest(
    val body: String,
    val stream: Boolean,
)

/**
 * Maps a provider-neutral [AiRequest] to the OpenAI Chat Completions JSON shape.
 *
 * Keys are inserted in a fixed order so the same request always produces byte-identical JSON.
 * Nothing is sent until the complete body has been validated, including every tool schema.
 */
internal class OpenAiRequestEncoder(
    private val config: OpenAiConfig,
    private val mapper: ObjectMapper = OpenAiJson.mapper,
) {
    fun encode(
        request: AiRequest,
        stream: Boolean,
        assistantToolCalls: List<OpenAiAssistantToolCalls> = emptyList(),
    ): PreparedOpenAiRequest {
        val key = config.effectiveApiKey
        if (key == null && !config.loopbackEndpoint) {
            throw OpenAiException(
                code = OpenAiErrorCode.MISSING_API_KEY,
                message = "OpenAI API key is required for non-loopback endpoint ${config.endpoint.host}",
            )
        }
        if (request.messages.isEmpty()) {
            invalidRequest("AiRequest.messages must not be empty")
        }

        val model = resolveModel(request)
        validateHistory(assistantToolCalls, request.messages)

        val root = mapper.createObjectNode()
        root.put("model", model)
        root.set<JsonNode>("messages", encodeMessages(request.messages, assistantToolCalls))

        val tools = encodeTools(request.tools)
        if (tools != null && !tools.isEmpty) {
            root.set<JsonNode>("tools", tools)
        }

        request.temperature?.let { temperature ->
            if (!temperature.isFinite() || temperature < 0.0 || temperature > 2.0) {
                invalidRequest("AiRequest.temperature must be finite and within 0.0..2.0")
            }
            root.put("temperature", temperature)
        }
        request.maxTokens?.let { maxTokens ->
            if (maxTokens < 1) invalidRequest("AiRequest.maxTokens must be >= 1")
            root.put("max_tokens", maxTokens)
        }
        if (stream) root.put("stream", true)

        val body = try {
            mapper.writeValueAsString(root)
        } catch (e: Exception) {
            throw OpenAiException(
                code = OpenAiErrorCode.INVALID_REQUEST,
                message = "OpenAI request could not be serialized",
            )
        }
        return PreparedOpenAiRequest(body = body, stream = stream)
    }

    private fun resolveModel(request: AiRequest): String {
        val override = request.model ?: return config.model.trim()
        if (override.isBlank()) invalidRequest("AiRequest.model must not be blank")
        return override.trim()
    }

    private fun validateHistory(
        history: List<OpenAiAssistantToolCalls>,
        messages: List<AiMessage>,
    ) {
        if (history.isEmpty()) return
        val seen = HashSet<Int>()
        for (turn in history) {
            val index = turn.assistantMessageIndex
            if (index !in messages.indices) {
                invalidRequest("assistant tool-call history index $index is out of range")
            }
            if (!seen.add(index)) {
                invalidRequest("assistant tool-call history index $index is duplicated")
            }
            if (messages[index].role != AiRole.ASSISTANT) {
                invalidRequest(
                    "assistant tool-call history index $index does not refer to an assistant message",
                )
            }
            if (turn.toolCalls.size > config.maxToolCalls) {
                invalidRequest(
                    "assistant tool-call history carries ${turn.toolCalls.size} calls, " +
                        "limit is ${config.maxToolCalls}",
                )
            }
            for (call in turn.toolCalls) validateToolCall(call)
        }
    }

    private fun encodeMessages(
        messages: List<AiMessage>,
        history: List<OpenAiAssistantToolCalls>,
    ): ArrayNode {
        val byIndex = history.associateBy { it.assistantMessageIndex }
        val array = mapper.createArrayNode()
        for ((index, message) in messages.withIndex()) {
            val node = mapper.createObjectNode()
            node.put("role", roleName(message.role))
            if (message.role == AiRole.TOOL) {
                val toolCallId = message.toolCallId
                if (toolCallId.isNullOrBlank()) {
                    invalidRequest("TOOL message at index $index requires a non-blank toolCallId")
                }
                node.put("content", message.content)
                node.put("tool_call_id", toolCallId)
                array.add(node)
                continue
            }

            val calls = byIndex[index]?.toolCalls.orEmpty()
            if (calls.isNotEmpty()) {
                if (message.content.isNotEmpty()) node.put("content", message.content)
                if (!message.name.isNullOrBlank()) node.put("name", message.name)
                node.set<JsonNode>("tool_calls", encodeToolCalls(calls))
            } else {
                node.put("content", message.content)
                if (!message.name.isNullOrBlank()) node.put("name", message.name)
            }
            array.add(node)
        }
        return array
    }

    private fun encodeTools(tools: List<AiToolDefinition>): ArrayNode? {
        if (tools.isEmpty()) return null
        val array = mapper.createArrayNode()
        for (tool in tools) {
            if (tool.name.isBlank()) invalidRequest("tool name must not be blank")
            if (tool.description.isBlank()) {
                invalidRequest("tool '${tool.name}' description must not be blank")
            }
            val schema = try {
                mapper.readTree(tool.jsonSchema)
            } catch (e: Exception) {
                invalidRequest("tool '${tool.name}' jsonSchema is not valid JSON")
            }
            if (schema == null || schema.isMissingNode || !schema.isObject) {
                invalidRequest("tool '${tool.name}' jsonSchema must be a JSON object")
            }

            val toolNode = array.addObject()
            toolNode.put("type", "function")
            val function = toolNode.putObject("function")
            function.put("name", tool.name)
            function.put("description", tool.description)
            function.set<JsonNode>("parameters", schema)
        }
        return array
    }

    private fun encodeToolCalls(calls: List<AiToolCall>): ArrayNode {
        val array = mapper.createArrayNode()
        for (call in calls) {
            validateToolCall(call)
            val node = array.addObject()
            node.put("id", call.id)
            node.put("type", "function")
            val function = node.putObject("function")
            function.put("name", call.name)
            function.put("arguments", call.argumentsJson)
        }
        return array
    }

    private fun validateToolCall(call: AiToolCall) {
        if (call.id.isBlank()) invalidRequest("tool call id must not be blank")
        if (call.name.isBlank()) invalidRequest("tool call '${call.id}' name must not be blank")
        if (call.argumentsJson.isBlank()) {
            invalidRequest("tool call '${call.id}' arguments must not be blank")
        }
        val parsed = try {
            mapper.readTree(call.argumentsJson)
        } catch (e: Exception) {
            invalidRequest("tool call '${call.id}' arguments are not valid JSON")
        }
        if (parsed == null || parsed.isMissingNode || !parsed.isObject) {
            invalidRequest("tool call '${call.id}' arguments must be a JSON object")
        }
    }

    private fun roleName(role: AiRole): String = when (role) {
        AiRole.SYSTEM -> "system"
        AiRole.USER -> "user"
        AiRole.ASSISTANT -> "assistant"
        AiRole.TOOL -> "tool"
    }
}
