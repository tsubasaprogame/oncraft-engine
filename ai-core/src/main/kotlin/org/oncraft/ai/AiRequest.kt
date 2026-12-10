package org.oncraft.ai

import com.fasterxml.jackson.annotation.JsonCreator
import com.fasterxml.jackson.annotation.JsonProperty
import com.fasterxml.jackson.annotation.JsonPropertyOrder

/**
 * Provider-neutral completion request.
 *
 * [tools] carries schemas and local handlers. Handlers are never serialized. [temperature] and
 * [maxTokens] are optional hints; adapters decide how to map them to a concrete provider.
 */
@JsonPropertyOrder("model", "messages", "tools", "temperature", "maxTokens")
data class AiRequest @JsonCreator constructor(
    @JsonProperty("model") val model: String? = null,
    @JsonProperty("messages") val messages: List<AiMessage> = emptyList(),
    @JsonProperty("tools") val tools: List<AiToolDefinition> = emptyList(),
    @JsonProperty("temperature") val temperature: Double? = null,
    @JsonProperty("maxTokens") val maxTokens: Int? = null,
)
