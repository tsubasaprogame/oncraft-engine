package org.oncraft.ai.openai

import com.fasterxml.jackson.databind.JsonNode
import org.oncraft.ai.AiResponse
import org.oncraft.ai.AiToolCall
import java.util.TreeMap

/**
 * Assembles one Chat Completions SSE stream into the same [AiResponse] the non-streamed path
 * would produce.
 *
 * Content deltas are emitted as they arrive. Tool-call fragments are keyed by provider `index`
 * (falling back to id/arrival order when an endpoint omits it) and their `arguments` strings are
 * concatenated in arrival order.
 */
internal class OpenAiStreamAccumulator(
    private val config: OpenAiConfig,
) {
    private class Segment {
        var id: String = ""
        var name: String = ""
        val arguments: StringBuilder = StringBuilder()
    }

    private val content = StringBuilder()
    private val segments = TreeMap<Int, Segment>()
    private val idToIndex = HashMap<String, Int>()
    private var finishReason: String? = null
    private var sawChoice = false

    var done: Boolean = false
        private set

    fun markDone() {
        done = true
    }

    /**
     * Accepts one decoded SSE event payload. Throws [OpenAiException] with
     * [OpenAiErrorCode.INVALID_RESPONSE] for malformed events.
     */
    fun accept(data: String, onDelta: (String) -> Unit) {
        if (done) return
        val root = try {
            OpenAiJson.mapper.readTree(data)
        } catch (e: Exception) {
            invalidResponse("stream event is not valid JSON")
        }
        if (root == null || root.isMissingNode || !root.isObject) {
            invalidResponse("stream event root must be a JSON object")
        }
        root.get("error")?.let { error ->
            if (!error.isNull) invalidResponse("stream event contains an error object")
        }

        val choices = root.get("choices")
        if (choices == null || choices.isNull) invalidResponse("stream event has no choices")
        if (!choices.isArray) invalidResponse("stream event choices must be an array")
        if (choices.isEmpty) return

        val choice = choices[0]
        if (!choice.isObject) invalidResponse("stream event choice must be an object")

        val delta = choice.get("delta")
        if (delta != null && !delta.isNull) {
            if (!delta.isObject) invalidResponse("stream event delta must be an object")
            val text = OpenAiResponseMapping.contentOf(delta.get("content"))
            if (text.isNotEmpty()) {
                content.append(text)
                onDelta(text)
            }
            val toolCalls = delta.get("tool_calls")
            if (toolCalls != null && !toolCalls.isNull) {
                if (!toolCalls.isArray) invalidResponse("stream delta tool_calls must be an array")
                for (fragment in toolCalls) acceptFragment(fragment)
            }
        }

        val finish = choice.get("finish_reason")
        if (finish != null && !finish.isNull) {
            if (!finish.isTextual) invalidResponse("stream finish_reason must be a string")
            finishReason = finish.textValue()
        }
        sawChoice = true
    }

    fun finish(): AiResponse {
        if (!sawChoice) invalidResponse("stream contained no choices")
        if (!done) invalidResponse("stream ended before [DONE]")

        val calls = segments.entries.map { (index, segment) ->
            if (segment.id.isEmpty()) invalidResponse("tool call fragment $index has no id")
            if (segment.name.isEmpty()) invalidResponse("tool call fragment $index has no name")
            AiToolCall(
                id = segment.id,
                name = segment.name,
                argumentsJson = segment.arguments.toString().ifBlank { "{}" },
            )
        }
        val reason = OpenAiResponseMapping.finishReason(finishReason, calls)
        return OpenAiResponseMapping.validate(config, content.toString(), calls, reason)
    }

    private fun acceptFragment(node: JsonNode) {
        if (!node.isObject) invalidResponse("tool call fragment must be an object")

        val indexNode = node.get("index")
        val index = when {
            indexNode == null || indexNode.isNull -> null
            indexNode.isIntegralNumber && indexNode.canConvertToInt() && indexNode.intValue() >= 0 ->
                indexNode.intValue()
            else -> invalidResponse("tool call fragment has an invalid index")
        }

        val idNode = node.get("id")
        val id = when {
            idNode == null || idNode.isNull -> null
            idNode.isTextual -> idNode.textValue().ifBlank {
                invalidResponse("tool call fragment has a blank id")
            }
            else -> invalidResponse("tool call fragment id must be a string")
        }

        val typeNode = node.get("type")
        if (typeNode != null && !typeNode.isNull &&
            (!typeNode.isTextual || typeNode.textValue() != "function")
        ) {
            invalidResponse("tool call fragment type must be 'function'")
        }

        val function = node.get("function")
        if (function != null && !function.isNull && !function.isObject) {
            invalidResponse("tool call fragment function must be an object")
        }

        val resolvedIndex = resolveIndex(index, id)
        val segment = segments.getOrPut(resolvedIndex) { Segment() }
        if (id != null) {
            if (segment.id.isEmpty()) {
                segment.id = id
            } else if (segment.id != id) {
                invalidResponse("tool call id changed within one stream index")
            }
        }

        if (function != null && function.isObject) {
            val nameNode = function.get("name")
            if (nameNode != null && !nameNode.isNull) {
                if (!nameNode.isTextual) {
                    invalidResponse("tool call fragment name must be a string")
                }
                val fragment = nameNode.textValue()
                if (fragment.isNotEmpty()) segment.name = mergeName(segment.name, fragment)
            }

            val argumentsNode = function.get("arguments")
            if (argumentsNode != null && !argumentsNode.isNull) {
                if (!argumentsNode.isTextual) {
                    invalidResponse("tool call fragment arguments must be a string")
                }
                segment.arguments.append(argumentsNode.textValue())
            }
        }
    }

    private fun resolveIndex(index: Int?, id: String?): Int {
        if (index != null) {
            if (id != null) {
                val known = idToIndex[id]
                if (known != null && known != index) {
                    invalidResponse("tool call id changed index within one stream")
                }
                idToIndex[id] = index
            }
            return index
        }
        if (id != null) idToIndex[id]?.let { return it }
        val fallback = (segments.keys.maxOrNull() ?: -1) + 1
        if (id != null) idToIndex[id] = fallback
        return fallback
    }

    private fun mergeName(current: String, fragment: String): String = when {
        current.isEmpty() -> fragment
        fragment == current -> current
        fragment.startsWith(current) -> fragment
        current.startsWith(fragment) -> current
        else -> current + fragment
    }
}
