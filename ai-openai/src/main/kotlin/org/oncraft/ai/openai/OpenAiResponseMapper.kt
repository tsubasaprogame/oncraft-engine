package org.oncraft.ai.openai

import com.fasterxml.jackson.databind.JsonNode
import org.oncraft.ai.AiFinishReason
import org.oncraft.ai.AiResponse
import org.oncraft.ai.AiToolCall

/**
 * Shared mapping rules for non-streamed and streamed completions.
 *
 * Provider values are mapped to [AiFinishReason] as documented in `docs/AI-OPENAI.md`. A nil
 * finish reason falls back to `TOOL_CALLS` when tool calls are present and `STOP` otherwise; an
 * unknown value becomes `ERROR`.
 */
internal object OpenAiResponseMapping {

    fun contentOf(node: JsonNode?): String {
        if (node == null || node.isMissingNode || node.isNull) return ""
        if (node.isTextual) return node.textValue()
        if (!node.isArray) invalidResponse("message content must be a string, array or null")

        val text = StringBuilder()
        for (part in node) {
            when {
                part.isTextual -> text.append(part.textValue())
                part.isObject -> {
                    val partText = part.get("text")
                    if (partText == null || !partText.isTextual) {
                        invalidResponse("message content part has no textual 'text' field")
                    }
                    text.append(partText.textValue())
                }
                else -> invalidResponse("message content array contains an unsupported part")
            }
        }
        return text.toString()
    }

    fun finishReason(text: String?, calls: List<AiToolCall>): AiFinishReason =
        when (text?.trim()?.lowercase()) {
            null, "" -> if (calls.isEmpty()) AiFinishReason.STOP else AiFinishReason.TOOL_CALLS
            "stop" -> AiFinishReason.STOP
            "tool_calls", "function_call" -> AiFinishReason.TOOL_CALLS
            "length" -> AiFinishReason.LENGTH
            "content_filter" -> AiFinishReason.CONTENT_FILTER
            else -> AiFinishReason.ERROR
        }

    fun validate(
        config: OpenAiConfig,
        content: String,
        calls: List<AiToolCall>,
        reason: AiFinishReason,
    ): AiResponse {
        if (calls.size > config.maxToolCalls) {
            invalidResponse(
                "response carries ${calls.size} tool calls, limit is ${config.maxToolCalls}",
            )
        }
        if (reason == AiFinishReason.TOOL_CALLS && calls.isEmpty()) {
            invalidResponse("finish_reason is tool_calls but the response has no tool calls")
        }
        if (content.isEmpty() && calls.isEmpty()) {
            invalidResponse("completion has neither content nor tool calls")
        }
        return AiResponse(content = content, toolCalls = calls, finishReason = reason)
    }
}

/** Maps a non-streamed Chat Completions response body. */
internal class OpenAiResponseMapper(
    private val config: OpenAiConfig,
) {
    fun parse(payload: ByteArray): AiResponse {
        if (payload.isEmpty()) invalidResponse("OpenAI response body is empty")
        val root = try {
            OpenAiJson.mapper.readTree(payload)
        } catch (e: Exception) {
            invalidResponse("OpenAI response is not valid JSON")
        }
        if (root == null || root.isMissingNode || !root.isObject) {
            invalidResponse("OpenAI response root must be a JSON object")
        }
        root.get("error")?.let { error ->
            if (!error.isNull) invalidResponse("OpenAI response contains an error object")
        }

        val choices = root.get("choices")
        if (choices == null || choices.isNull || !choices.isArray || choices.isEmpty) {
            invalidResponse("OpenAI response has no choices")
        }
        val choice = choices[0]
        if (!choice.isObject) invalidResponse("OpenAI response choice must be an object")

        val message = choice.get("message")
        if (message == null || message.isNull || !message.isObject) {
            invalidResponse("OpenAI response choice has no message object")
        }

        val content = OpenAiResponseMapping.contentOf(message.get("content"))
        val calls = parseToolCalls(message.get("tool_calls"))
        val finishNode = choice.get("finish_reason")
        val finishText = when {
            finishNode == null || finishNode.isNull -> null
            finishNode.isTextual -> finishNode.textValue()
            else -> invalidResponse("finish_reason must be a string or null")
        }
        val reason = OpenAiResponseMapping.finishReason(finishText, calls)
        return OpenAiResponseMapping.validate(config, content, calls, reason)
    }

    private fun parseToolCalls(node: JsonNode?): List<AiToolCall> {
        if (node == null || node.isNull) return emptyList()
        if (!node.isArray) invalidResponse("tool_calls must be an array")

        val calls = ArrayList<AiToolCall>(node.size())
        for (item in node) {
            if (!item.isObject) invalidResponse("tool_calls entry must be an object")

            val idNode = item.get("id")
            if (idNode == null || !idNode.isTextual || idNode.textValue().isBlank()) {
                invalidResponse("tool_call is missing a non-blank id")
            }
            val typeNode = item.get("type")
            if (typeNode != null && !typeNode.isNull &&
                (!typeNode.isTextual || typeNode.textValue() != "function")
            ) {
                invalidResponse("tool_call type must be 'function'")
            }

            val function = item.get("function")
            if (function == null || function.isNull || !function.isObject) {
                invalidResponse("tool_call is missing a function object")
            }
            val nameNode = function.get("name")
            if (nameNode == null || !nameNode.isTextual || nameNode.textValue().isBlank()) {
                invalidResponse("tool_call function is missing a non-blank name")
            }

            val argumentsNode = function.get("arguments")
            val arguments = when {
                argumentsNode == null || argumentsNode.isNull -> "{}"
                argumentsNode.isTextual -> argumentsNode.textValue().ifBlank { "{}" }
                else -> invalidResponse("tool_call arguments must be a JSON string")
            }
            calls += AiToolCall(
                id = idNode.textValue(),
                name = nameNode.textValue(),
                argumentsJson = arguments,
            )
        }
        if (calls.size > config.maxToolCalls) {
            invalidResponse(
                "response carries ${calls.size} tool calls, limit is ${config.maxToolCalls}",
            )
        }
        return calls
    }
}
