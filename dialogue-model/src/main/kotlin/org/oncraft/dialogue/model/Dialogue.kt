package org.oncraft.dialogue.model

import com.fasterxml.jackson.annotation.JsonCreator
import com.fasterxml.jackson.annotation.JsonIgnore
import com.fasterxml.jackson.annotation.JsonProperty

/**
 * Универсальная модель диалога.
 *
 * Поддерживает множественные триггеры, источники, области видимости
 * и режимы отображения.
 */
data class Dialogue @JsonCreator constructor(
    @JsonProperty("id") val id: String,
    @JsonProperty("title") val title: String = "",
    @JsonProperty("startNodeId") val startNodeId: String,
    @JsonProperty("nodes") val nodes: Map<String, DialogueNode>,
    @JsonProperty("source") val source: DialogueSource = DialogueSource.NPC,
    @JsonProperty("scope") val scope: DialogueScope = DialogueScope.ONLY_ME,
    @JsonProperty("mode") val mode: DialogueMode = DialogueMode.PAUSE,
    @JsonProperty("priority") val priority: Int = 0,
    @JsonProperty("triggers") val triggers: List<DialogueTrigger> = emptyList()
) {
    init {
        require(id.isNotBlank()) { "id must not be blank" }
        require(nodes.containsKey(startNodeId)) {
            "startNodeId '$startNodeId' not found in nodes"
        }
    }

    @get:JsonIgnore
    val nodeCount: Int get() = nodes.size

    fun startNode(): DialogueNode = nodes[startNodeId]!!

    fun findNode(nodeId: String): DialogueNode? = nodes[nodeId]
}
