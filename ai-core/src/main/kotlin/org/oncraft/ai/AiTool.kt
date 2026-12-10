package org.oncraft.ai

import com.fasterxml.jackson.annotation.JsonCreator
import com.fasterxml.jackson.annotation.JsonIgnore
import com.fasterxml.jackson.annotation.JsonProperty
import com.fasterxml.jackson.annotation.JsonPropertyOrder
import com.fasterxml.jackson.databind.JsonNode
import org.oncraft.core.errors.Result

/**
 * Suspended tool handler. Arguments are already parsed, bounded and schema-checked by
 * [AiToolRegistry]; the handler only implements the operation.
 */
typealias AiToolHandler = suspend (Map<String, JsonNode>) -> Result<JsonNode>

private fun unboundToolHandler(): AiToolHandler = {
    Result.Failure(
        AiException(
            AiErrorCode.TOOL_HANDLER_UNAVAILABLE,
            "Tool handler is not bound; definitions decoded from JSON are metadata only",
        ),
    )
}

/**
 * Declarative tool definition.
 *
 * [handler] is local runtime code and is intentionally ignored by Jackson. A definition decoded
 * from JSON therefore carries an unbound handler; invoking it directly fails with
 * [AiErrorCode.TOOL_HANDLER_UNAVAILABLE], and executing it through [AiToolRegistry] surfaces
 * [AiErrorCode.TOOL_HANDLER_FAILED] with the original failure as its cause. Callers must re-bind
 * handlers locally before registration.
 *
 * [jsonSchema] is a JSON object string. The registry validates its shape and uses the small,
 * deterministic subset documented in `docs/AI-CORE.md` (top-level object type, `required`, and
 * `properties`). Unsupported JSON Schema keywords are ignored rather than silently emulated.
 */
@JsonPropertyOrder("name", "description", "jsonSchema")
data class AiToolDefinition @JsonCreator constructor(
    @JsonProperty("name") val name: String,
    @JsonProperty("description") val description: String,
    @JsonProperty("jsonSchema") val jsonSchema: String,
    @get:JsonIgnore val handler: AiToolHandler = unboundToolHandler(),
)

/** A tool call requested by a model. [argumentsJson] must be a JSON object string. */
@JsonPropertyOrder("id", "name", "argumentsJson")
data class AiToolCall @JsonCreator constructor(
    @JsonProperty("id") val id: String,
    @JsonProperty("name") val name: String,
    @JsonProperty("argumentsJson") val argumentsJson: String = "{}",
)
