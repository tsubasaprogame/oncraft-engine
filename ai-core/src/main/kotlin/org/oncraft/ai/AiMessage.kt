package org.oncraft.ai

import com.fasterxml.jackson.annotation.JsonCreator
import com.fasterxml.jackson.annotation.JsonProperty
import com.fasterxml.jackson.annotation.JsonPropertyOrder

/**
 * One conversation message.
 *
 * [toolCallId] links a [AiRole.TOOL] result to the assistant tool call that produced it. [name]
 * is the optional participant/tool name used by some providers.
 */
@JsonPropertyOrder("role", "content", "name", "toolCallId")
data class AiMessage @JsonCreator constructor(
    @JsonProperty("role") val role: AiRole,
    @JsonProperty("content") val content: String = "",
    @JsonProperty("name") val name: String? = null,
    @JsonProperty("toolCallId") val toolCallId: String? = null,
)
