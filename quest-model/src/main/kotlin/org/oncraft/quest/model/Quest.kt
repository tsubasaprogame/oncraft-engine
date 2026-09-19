package org.oncraft.quest.model

import com.fasterxml.jackson.annotation.JsonProperty

data class Quest(
    @JsonProperty("id") val id: String,
    @JsonProperty("title") val title: String,
    @JsonProperty("version") val version: String = "1.0",
    @JsonProperty("startLocationId") val startLocationId: String,
    @JsonProperty("parameters") val parameters: List<Parameter> = emptyList(),
    @JsonProperty("locations") val locations: Map<String, Location>,
    @JsonProperty("actions") val actions: Map<String, String> = emptyMap(),
    @JsonProperty("factionId") val factionId: String? = null,
    @JsonProperty("triggers") val triggers: List<QuestTrigger> = emptyList()
) {
    companion object {
        /**
         * Validates basic quest structure: id, title, and parameter types.
         * For comprehensive validation (reachability, registered actions, etc.),
         * use [org.oncraft.quest.model.validation.QuestValidator].
         *
         * Throws [IllegalArgumentException] on validation failure.
         */
        fun validate(quest: Quest): Quest {
            require(quest.id.isNotBlank()) { "Quest id must not be blank" }
            require(quest.title.isNotBlank()) { "Quest title must not be blank" }
            // Validate parameter types match their initial values
            for (param in quest.parameters) {
                Parameter.validate(param)
            }
            return quest
        }
    }
}
