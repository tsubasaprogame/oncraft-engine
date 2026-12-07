package org.oncraft.dialogue.model

import com.fasterxml.jackson.annotation.JsonCreator
import com.fasterxml.jackson.annotation.JsonProperty

/**
 * Один вариант ответа игрока.
 * nextNodeId = null → диалог завершается.
 */
data class DialogueChoice @JsonCreator constructor(
    @JsonProperty("id") val id: String,
    @JsonProperty("text") val text: String,
    @JsonProperty("conditions") val conditions: List<DialogueCondition> = emptyList(),
    @JsonProperty("actions") val actions: List<DialogueAction> = emptyList(),
    @JsonProperty("nextNodeId") val nextNodeId: String? = null
)
