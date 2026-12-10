package org.oncraft.ai

import com.fasterxml.jackson.annotation.JsonInclude
import com.fasterxml.jackson.databind.DeserializationFeature
import com.fasterxml.jackson.databind.JsonNode
import com.fasterxml.jackson.databind.ObjectMapper
import com.fasterxml.jackson.databind.SerializationFeature
import com.fasterxml.jackson.databind.node.ObjectNode
import com.fasterxml.jackson.module.kotlin.KotlinModule
import org.oncraft.core.errors.Result

/**
 * Jackson codec for AI DTOs.
 *
 * The mapper ignores unknown fields, omits nulls, orders map keys and never enables a provider
 * module. Tool handlers are local functions and are not serialized; see [AiToolDefinition].
 */
object AiJson {
    internal val mapper: ObjectMapper = ObjectMapper()
        .registerModule(KotlinModule.Builder().build())
        .configure(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES, false)
        .setSerializationInclusion(JsonInclude.Include.NON_NULL)
        .enable(SerializationFeature.ORDER_MAP_ENTRIES_BY_KEYS)

    fun encodeMessage(value: AiMessage): Result<String> = encode(value, "message")

    fun decodeMessage(json: String): Result<AiMessage> = decode(json, "message")

    fun encodeToolCall(value: AiToolCall): Result<String> = encode(value, "tool call")

    fun decodeToolCall(json: String): Result<AiToolCall> = decode(json, "tool call")

    fun encodeToolDefinition(value: AiToolDefinition): Result<String> =
        encode(value, "tool definition")

    /**
     * Decodes tool metadata and binds no handler. This is intentionally manual: tool definitions
     * contain a local function property that must never be constructed from untrusted JSON.
     */
    fun decodeToolDefinition(json: String): Result<AiToolDefinition> {
        if (json.isBlank()) {
            return aiFailure(AiErrorCode.INVALID_JSON, "AI tool definition JSON is empty")
        }
        return try {
            decodeToolDefinitionNode(mapper.readTree(json))
        } catch (e: Exception) {
            aiFailure(
                AiErrorCode.INVALID_JSON,
                "AI tool definition JSON is invalid: ${e.message}",
                e,
            )
        }
    }

    fun encodeRequest(value: AiRequest): Result<String> = encode(value, "request")

    /**
     * Decodes a request. Tools are decoded as metadata with unbound handlers; callers must
     * re-bind executable tools locally. This avoids ever reflecting a function property from JSON.
     */
    fun decodeRequest(json: String): Result<AiRequest> {
        if (json.isBlank()) {
            return aiFailure(AiErrorCode.INVALID_JSON, "AI request JSON is empty")
        }
        return try {
            val node = mapper.readTree(json)
            if (node == null || node.isMissingNode || !node.isObject) {
                return aiFailure(AiErrorCode.INVALID_JSON, "AI request JSON root must be an object")
            }
            val root = node as ObjectNode

            val modelNode = root.get("model")
            val model = when {
                modelNode == null || modelNode.isNull -> null
                modelNode.isTextual -> modelNode.textValue()
                else -> return aiFailure(
                    AiErrorCode.INVALID_JSON,
                    "AI request field 'model' must be a string or null",
                )
            }

            val messagesNode = root.get("messages")
            val messages = when {
                messagesNode == null || messagesNode.isNull -> emptyList()
                !messagesNode.isArray -> return aiFailure(
                    AiErrorCode.INVALID_JSON,
                    "AI request field 'messages' must be an array",
                )
                else -> {
                    val decoded = ArrayList<AiMessage>(messagesNode.size())
                    for (item in messagesNode) {
                        decoded += mapper.treeToValue(item, AiMessage::class.java)
                    }
                    decoded
                }
            }

            val toolsNode = root.get("tools")
            val tools = when {
                toolsNode == null || toolsNode.isNull -> emptyList()
                !toolsNode.isArray -> return aiFailure(
                    AiErrorCode.INVALID_JSON,
                    "AI request field 'tools' must be an array",
                )
                else -> {
                    val decoded = ArrayList<AiToolDefinition>(toolsNode.size())
                    for (item in toolsNode) {
                        when (val tool = decodeToolDefinitionNode(item)) {
                            is Result.Success -> decoded += tool.value
                            is Result.Failure -> return tool
                        }
                    }
                    decoded
                }
            }

            val temperatureNode = root.get("temperature")
            val temperature = when {
                temperatureNode == null || temperatureNode.isNull -> null
                temperatureNode.isNumber -> temperatureNode.doubleValue()
                else -> return aiFailure(
                    AiErrorCode.INVALID_JSON,
                    "AI request field 'temperature' must be a number or null",
                )
            }

            val maxTokensNode = root.get("maxTokens")
            val maxTokens = when {
                maxTokensNode == null || maxTokensNode.isNull -> null
                maxTokensNode.isIntegralNumber && maxTokensNode.canConvertToInt() ->
                    maxTokensNode.intValue()
                else -> return aiFailure(
                    AiErrorCode.INVALID_JSON,
                    "AI request field 'maxTokens' must be an integer or null",
                )
            }

            Result.Success(
                AiRequest(
                    model = model,
                    messages = messages,
                    tools = tools,
                    temperature = temperature,
                    maxTokens = maxTokens,
                ),
            )
        } catch (e: Exception) {
            aiFailure(
                AiErrorCode.INVALID_JSON,
                "AI request JSON is invalid: ${e.message}",
                e,
            )
        }
    }

    fun encodeResponse(value: AiResponse): Result<String> = encode(value, "response")

    fun decodeResponse(json: String): Result<AiResponse> = decode(json, "response")

    private fun decodeToolDefinitionNode(node: JsonNode?): Result<AiToolDefinition> {
        if (node == null || node.isMissingNode || !node.isObject) {
            return aiFailure(
                AiErrorCode.INVALID_JSON,
                "AI tool definition JSON root must be an object",
            )
        }
        val name = node.get("name")
        val description = node.get("description")
        val jsonSchema = node.get("jsonSchema")
        if (name == null || !name.isTextual ||
            description == null || !description.isTextual ||
            jsonSchema == null || !jsonSchema.isTextual
        ) {
            return aiFailure(
                AiErrorCode.INVALID_JSON,
                "AI tool definition requires textual 'name', 'description' and 'jsonSchema'",
            )
        }
        return Result.Success(
            AiToolDefinition(
                name = name.textValue(),
                description = description.textValue(),
                jsonSchema = jsonSchema.textValue(),
            ),
        )
    }

    private fun encode(value: Any, label: String): Result<String> = try {
        Result.Success(mapper.writeValueAsString(value))
    } catch (e: Exception) {
        aiFailure(
            AiErrorCode.INVALID_JSON,
            "AI $label JSON write failed: ${e.message}",
            e,
        )
    }

    private inline fun <reified T> decode(json: String, label: String): Result<T> {
        if (json.isBlank()) {
            return aiFailure(AiErrorCode.INVALID_JSON, "AI $label JSON is empty")
        }
        return try {
            Result.Success(mapper.readValue(json, T::class.java))
        } catch (e: Exception) {
            aiFailure(
                AiErrorCode.INVALID_JSON,
                "AI $label JSON is invalid: ${e.message}",
                e,
            )
        }
    }
}
