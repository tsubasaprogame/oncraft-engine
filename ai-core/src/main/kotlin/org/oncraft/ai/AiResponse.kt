package org.oncraft.ai

import com.fasterxml.jackson.annotation.JsonCreator
import com.fasterxml.jackson.annotation.JsonProperty
import com.fasterxml.jackson.annotation.JsonPropertyOrder

/** Why a completion stopped. Unknown provider values should be mapped by the adapter. */
enum class AiFinishReason {
    STOP,
    TOOL_CALLS,
    LENGTH,
    CONTENT_FILTER,
    ERROR,
}

/**
 * Provider-neutral completion response.
 *
 * A response carrying [toolCalls] is executed by [AiOrchestrator] and fed back as [AiRole.TOOL]
 * messages. [content] may be empty when the model only requested tools.
 */
@JsonPropertyOrder("content", "toolCalls", "finishReason")
data class AiResponse @JsonCreator constructor(
    @JsonProperty("content") val content: String = "",
    @JsonProperty("toolCalls") val toolCalls: List<AiToolCall> = emptyList(),
    @JsonProperty("finishReason") val finishReason: AiFinishReason = AiFinishReason.STOP,
)
