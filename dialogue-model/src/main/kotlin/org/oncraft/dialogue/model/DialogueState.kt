package org.oncraft.dialogue.model

import com.fasterxml.jackson.annotation.JsonIgnore
import com.fasterxml.jackson.annotation.JsonProperty

/**
 * Runtime-состояние диалога.
 */
data class DialogueState(
    @JsonProperty("dialogueId") val dialogueId: String,
    @JsonProperty("currentNodeId") val currentNodeId: String,
    @JsonProperty("visitedNodeIds") val visitedNodeIds: Set<String> = emptySet(),
    @JsonProperty("participants") val participants: Set<String> = emptySet(),
    @JsonProperty("initiatorId") val initiatorId: String? = null,
    @JsonProperty("scope") val scope: DialogueScope = DialogueScope.ONLY_ME
) {
    @get:JsonIgnore
    val isAtStart: Boolean get() = visitedNodeIds.size <= 1

    fun moveTo(nodeId: String): DialogueState =
        copy(currentNodeId = nodeId, visitedNodeIds = visitedNodeIds + nodeId)

    companion object {
        fun start(dialogue: Dialogue): DialogueState =
            DialogueState(
                dialogueId = dialogue.id,
                currentNodeId = dialogue.startNodeId,
                visitedNodeIds = setOf(dialogue.startNodeId),
                scope = dialogue.scope
            )
    }
}
