package org.oncraft.ai

import com.fasterxml.jackson.databind.JsonNode
import com.fasterxml.jackson.databind.node.ObjectNode
import org.oncraft.core.errors.Result
import kotlin.coroutines.cancellation.CancellationException

/**
 * Local registry of executable tools.
 *
 * Registration is validated up front: unique, well-formed names; non-blank descriptions; a JSON
 * object schema; and an optional allowlist. Execution parses arguments as a JSON object, enforces
 * a raw byte budget, checks the small deterministic schema subset described in `docs/AI-CORE.md`,
 * and invokes the local handler.
 *
 * The registry never performs I/O itself and ships no shell, filesystem or network tool. Callers
 * decide which tools exist; [allowlist] is an additional gate for a curated subset.
 */
class AiToolRegistry(
    allowlist: Set<String>? = null,
    val maxCallsPerResponse: Int = DEFAULT_MAX_CALLS_PER_RESPONSE,
    val maxArgumentBytes: Int = DEFAULT_MAX_ARGUMENT_BYTES,
) {
    private val allowedNames: Set<String>? = allowlist?.toSet()
    private val tools = LinkedHashMap<String, AiToolDefinition>()
    private val schemaNodes = LinkedHashMap<String, ObjectNode>()

    init {
        require(maxCallsPerResponse >= 1) {
            "maxCallsPerResponse must be >= 1, got $maxCallsPerResponse"
        }
        require(maxArgumentBytes >= 1) {
            "maxArgumentBytes must be >= 1, got $maxArgumentBytes"
        }
    }

    /** Registers one tool. Returns [AiErrorCode.DUPLICATE_TOOL] for a repeated name. */
    fun register(tool: AiToolDefinition): Result<Unit> = registerAll(listOf(tool))

    /**
     * Registers all [definitions] atomically. If any definition is invalid, no tool is added.
     * Registration order is preserved and is the order returned by [definitions].
     */
    fun registerAll(definitions: List<AiToolDefinition>): Result<Unit> {
        val nextTools = LinkedHashMap(tools)
        val nextSchemas = LinkedHashMap(schemaNodes)

        for (tool in definitions) {
            val schema = when (val result = validateDefinition(tool)) {
                is Result.Success -> result.value
                is Result.Failure -> return result
            }
            if (nextTools.containsKey(tool.name)) {
                return aiFailure(
                    AiErrorCode.DUPLICATE_TOOL,
                    "Tool '${tool.name}' is already registered",
                )
            }
            nextTools[tool.name] = tool
            nextSchemas[tool.name] = schema
        }

        tools.clear()
        tools.putAll(nextTools)
        schemaNodes.clear()
        schemaNodes.putAll(nextSchemas)
        return Result.Success(Unit)
    }

    /** Tool definitions in registration order. Handlers remain local and are not serialized. */
    fun definitions(): List<AiToolDefinition> = tools.values.toList()

    /** Returns a registered tool or `null`. */
    fun tool(name: String): AiToolDefinition? = tools[name]

    /** True when [name] is registered and allowed. */
    fun contains(name: String): Boolean = tools.containsKey(name)

    /**
     * Parses and schema-checks [call] arguments without invoking the handler.
     * Returns [AiErrorCode.UNKNOWN_TOOL] for an unknown name.
     */
    fun parseArguments(call: AiToolCall): Result<Map<String, JsonNode>> {
        val tool = tools[call.name]
            ?: return aiFailure(AiErrorCode.UNKNOWN_TOOL, "Unknown tool '${call.name}'")
        return parseArguments(tool, call.argumentsJson)
    }

    /**
     * Validates a model response's tool calls before any handler runs.
     *
     * Checks the per-response call cap, non-blank ids/names, duplicate ids and unknown tools.
     * Argument parsing and schema checks happen in [execute].
     */
    fun validateCalls(calls: List<AiToolCall>): Result<Unit> {
        if (calls.size > maxCallsPerResponse) {
            return aiFailure(
                AiErrorCode.TOO_MANY_TOOL_CALLS,
                "Response carries ${calls.size} tool calls, limit is $maxCallsPerResponse",
            )
        }
        val seenIds = LinkedHashSet<String>()
        for (call in calls) {
            if (call.id.isBlank()) {
                return aiFailure(AiErrorCode.MISSING_TOOL_CALL_ID, "Tool call id must not be blank")
            }
            if (call.name.isBlank()) {
                return aiFailure(
                    AiErrorCode.MISSING_TOOL_CALL_NAME,
                    "Tool call '${call.id}' has a blank tool name",
                )
            }
            if (!seenIds.add(call.id)) {
                return aiFailure(
                    AiErrorCode.DUPLICATE_TOOL_CALL_ID,
                    "Duplicate tool call id '${call.id}'",
                )
            }
            if (!tools.containsKey(call.name)) {
                return aiFailure(
                    AiErrorCode.UNKNOWN_TOOL,
                    "Tool call '${call.id}' names unknown tool '${call.name}'",
                )
            }
        }
        return Result.Success(Unit)
    }

    /**
     * Parses arguments and invokes the local handler.
     *
     * Handler failures and exceptions surface as [AiErrorCode.TOOL_HANDLER_FAILED]; coroutine
     * cancellation is rethrown.
     */
    suspend fun execute(call: AiToolCall): Result<JsonNode> {
        val tool = tools[call.name]
            ?: return aiFailure(AiErrorCode.UNKNOWN_TOOL, "Unknown tool '${call.name}'")
        val arguments = when (val parsed = parseArguments(tool, call.argumentsJson)) {
            is Result.Success -> parsed.value
            is Result.Failure -> return parsed
        }

        return try {
            when (val output = tool.handler(arguments)) {
                is Result.Success -> Result.Success(output.value)
                is Result.Failure -> aiFailure(
                    AiErrorCode.TOOL_HANDLER_FAILED,
                    "Tool '${tool.name}' failed: ${output.error.message}",
                    output.error,
                )
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            aiFailure(
                AiErrorCode.TOOL_HANDLER_FAILED,
                "Tool '${tool.name}' threw ${e::class.simpleName}: ${e.message}",
                e,
            )
        }
    }

    private fun validateDefinition(tool: AiToolDefinition): Result<ObjectNode> {
        if (tool.name.isBlank()) {
            return aiFailure(AiErrorCode.INVALID_TOOL, "Tool name must not be blank")
        }
        if (!TOOL_NAME_PATTERN.matches(tool.name)) {
            return aiFailure(
                AiErrorCode.INVALID_TOOL,
                "Tool name '${tool.name}' must match ${TOOL_NAME_PATTERN.pattern}",
            )
        }
        if (tool.description.isBlank()) {
            return aiFailure(
                AiErrorCode.INVALID_TOOL,
                "Tool '${tool.name}' description must not be blank",
            )
        }
        val allowed = allowedNames
        if (allowed != null && tool.name !in allowed) {
            return aiFailure(
                AiErrorCode.TOOL_NOT_ALLOWED,
                "Tool '${tool.name}' is not in the registry allowlist",
            )
        }

        val node = try {
            AiJson.mapper.readTree(tool.jsonSchema)
        } catch (e: Exception) {
            return aiFailure(
                AiErrorCode.INVALID_TOOL_SCHEMA,
                "Tool '${tool.name}' JSON schema is invalid: ${e.message}",
                e,
            )
        }
        if (node == null || node.isMissingNode || !node.isObject) {
            return aiFailure(
                AiErrorCode.INVALID_TOOL_SCHEMA,
                "Tool '${tool.name}' JSON schema must be a JSON object",
            )
        }
        val schema = node as ObjectNode
        return when (val shape = validateSchemaShape(tool.name, schema)) {
            is Result.Success -> Result.Success(schema)
            is Result.Failure -> shape
        }
    }

    private fun validateSchemaShape(toolName: String, schema: ObjectNode): Result<Unit> {
        val type = schema.get("type")
        if (type != null && !type.isNull) {
            if (!type.isTextual || type.textValue() != "object") {
                return aiFailure(
                    AiErrorCode.INVALID_TOOL_SCHEMA,
                    "Tool '$toolName' root schema type must be 'object'",
                )
            }
        }

        val required = schema.get("required")
        if (required != null && !required.isNull) {
            if (!required.isArray) {
                return aiFailure(
                    AiErrorCode.INVALID_TOOL_SCHEMA,
                    "Tool '$toolName' schema 'required' must be an array",
                )
            }
            for (item in required) {
                if (!item.isTextual || item.textValue().isBlank()) {
                    return aiFailure(
                        AiErrorCode.INVALID_TOOL_SCHEMA,
                        "Tool '$toolName' schema 'required' must contain non-blank strings",
                    )
                }
            }
        }

        val properties = schema.get("properties")
        if (properties != null && !properties.isNull) {
            if (!properties.isObject) {
                return aiFailure(
                    AiErrorCode.INVALID_TOOL_SCHEMA,
                    "Tool '$toolName' schema 'properties' must be an object",
                )
            }
            val fields = properties.fields()
            while (fields.hasNext()) {
                val (name, property) = fields.next()
                if (name.isBlank() || !property.isObject) {
                    return aiFailure(
                        AiErrorCode.INVALID_TOOL_SCHEMA,
                        "Tool '$toolName' schema property '$name' must be a non-blank object",
                    )
                }
                val typeNode = property.get("type") ?: continue
                if (!isValidTypeNode(typeNode)) {
                    return aiFailure(
                        AiErrorCode.INVALID_TOOL_SCHEMA,
                        "Tool '$toolName' schema property '$name' has an invalid type",
                    )
                }
            }
        }

        return Result.Success(Unit)
    }

    private fun isValidTypeNode(node: JsonNode): Boolean {
        if (node.isTextual) return node.textValue().isNotBlank()
        if (!node.isArray || node.isEmpty) return false
        for (item in node) {
            if (!item.isTextual || item.textValue().isBlank()) return false
        }
        return true
    }

    private fun parseArguments(
        tool: AiToolDefinition,
        argumentsJson: String,
    ): Result<Map<String, JsonNode>> {
        val byteCount = argumentsJson.toByteArray(Charsets.UTF_8).size
        if (byteCount > maxArgumentBytes) {
            return aiFailure(
                AiErrorCode.ARGUMENTS_TOO_LARGE,
                "Tool '${tool.name}' arguments are $byteCount bytes, limit is $maxArgumentBytes",
            )
        }
        if (argumentsJson.isBlank()) {
            return aiFailure(
                AiErrorCode.INVALID_TOOL_ARGUMENTS,
                "Tool '${tool.name}' arguments must be a JSON object, not blank",
            )
        }

        val node = try {
            AiJson.mapper.readTree(argumentsJson)
        } catch (e: Exception) {
            return aiFailure(
                AiErrorCode.INVALID_TOOL_ARGUMENTS,
                "Tool '${tool.name}' arguments are invalid JSON: ${e.message}",
                e,
            )
        }
        if (node == null || node.isMissingNode || !node.isObject) {
            return aiFailure(
                AiErrorCode.INVALID_TOOL_ARGUMENTS,
                "Tool '${tool.name}' arguments must be a JSON object",
            )
        }
        val argumentsNode = node as ObjectNode
        val schema = schemaNodes[tool.name]
            ?: return aiFailure(
                AiErrorCode.INVALID_TOOL_SCHEMA,
                "Tool '${tool.name}' schema is unavailable",
            )

        when (val validation = validateArguments(schema, argumentsNode)) {
            is Result.Success -> Unit
            is Result.Failure -> return validation
        }

        val arguments = LinkedHashMap<String, JsonNode>()
        argumentsNode.fields().forEach { (key, value) -> arguments[key] = value }
        return Result.Success(arguments)
    }

    private fun validateArguments(schema: ObjectNode, arguments: ObjectNode): Result<Unit> {
        val required = schema.get("required")
        if (required != null && required.isArray) {
            for (item in required) {
                val name = item.textValue()
                if (!arguments.has(name)) {
                    return aiFailure(
                        AiErrorCode.MISSING_TOOL_ARGUMENT,
                        "Required tool argument '$name' is missing",
                    )
                }
            }
        }

        val properties = schema.get("properties")
        if (properties != null && properties.isObject) {
            val fields = arguments.fields()
            while (fields.hasNext()) {
                val (name, value) = fields.next()
                val property = properties.get(name) ?: continue
                val typeNode = property.get("type") ?: continue
                if (!matchesType(value, typeNode)) {
                    return aiFailure(
                        AiErrorCode.INVALID_TOOL_ARGUMENTS,
                        "Tool argument '$name' does not match schema type $typeNode",
                    )
                }
            }
        }
        return Result.Success(Unit)
    }

    private fun matchesType(value: JsonNode, typeNode: JsonNode): Boolean {
        if (typeNode.isTextual) return matchesType(value, typeNode.textValue())
        if (typeNode.isArray) {
            for (item in typeNode) {
                if (item.isTextual && matchesType(value, item.textValue())) return true
            }
            return false
        }
        // Unknown schema forms are not emulated; do not block a call on them.
        return true
    }

    private fun matchesType(value: JsonNode, type: String): Boolean = when (type) {
        "object" -> value.isObject
        "array" -> value.isArray
        "string" -> value.isTextual
        "number" -> value.isNumber
        "integer" -> value.isIntegralNumber
        "boolean" -> value.isBoolean
        "null" -> value.isNull
        else -> true
    }

    companion object {
        const val DEFAULT_MAX_CALLS_PER_RESPONSE: Int = 8
        const val DEFAULT_MAX_ARGUMENT_BYTES: Int = 16 * 1024

        private val TOOL_NAME_PATTERN = Regex("[A-Za-z0-9_-]{1,64}")
    }
}
