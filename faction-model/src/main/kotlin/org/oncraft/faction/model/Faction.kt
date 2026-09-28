package org.oncraft.faction.model

import com.fasterxml.jackson.annotation.JsonProperty

/**
 * Фракция. Data-driven: добавление новой = новый JSON, ноль кода.
 * DLC-friendly.
 */
data class Faction(
    @JsonProperty("id") val id: String,
    @JsonProperty("name") val name: String,
    @JsonProperty("description") val description: String = "",
    @JsonProperty("startingReputation") val startingReputation: Int = 0,
    @JsonProperty("hostileTo") val hostileTo: List<String> = emptyList(),
    @JsonProperty("alliedTo") val alliedTo: List<String> = emptyList(),
    @JsonProperty("aiProfile") val aiProfile: String = "default"
) {
    init {
        require(id.isNotBlank()) { "faction id must not be blank" }
        require(name.isNotBlank()) { "faction name must not be blank" }
        require(startingReputation in -100..100) {
            "startingReputation must be in [-100, 100], got $startingReputation"
        }
    }
}
