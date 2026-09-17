package org.oncraft.quest.model

import com.fasterxml.jackson.annotation.JsonProperty

data class Transition(
    @JsonProperty("id") val id: String,
    @JsonProperty("targetLocationId") val targetLocationId: String,
    @JsonProperty("text") val text: String,
    @JsonProperty("conditions") val conditions: List<Condition> = emptyList(),
    @JsonProperty("actions") val actions: List<String> = emptyList(),
    @JsonProperty("hidden") val hidden: Boolean = false
) {
    init {
        require(id.isNotBlank()) { "Transition id must not be blank" }
        require(targetLocationId.isNotBlank()) { "Target location id must not be blank" }
        require(text.isNotBlank()) { "Transition text must not be blank" }
    }
}
