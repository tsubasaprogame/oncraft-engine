package org.oncraft.space.model

import com.fasterxml.jackson.annotation.JsonCreator
import com.fasterxml.jackson.annotation.JsonProperty

data class Facility @JsonCreator constructor(
    @JsonProperty("id") val id: String,
    @JsonProperty("name") val name: String,
    @JsonProperty("type") val type: FacilityType,
    @JsonProperty("description") val description: String = "",
    @JsonProperty("available") val available: Boolean = true,
    // TD-21.6-e: hub-диалог при входе (auto-open).
    @JsonProperty("hubDialogueId") val hubDialogueId: String? = null,
    @JsonProperty("hubNpcId") val hubNpcId: String? = null,
)
