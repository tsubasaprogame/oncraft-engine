package org.oncraft.galaxy.model

import com.fasterxml.jackson.annotation.JsonCreator
import com.fasterxml.jackson.annotation.JsonProperty

data class Facility @JsonCreator constructor(
    @JsonProperty("id") val id: String,
    @JsonProperty("name") val name: String,
    @JsonProperty("type") val type: FacilityType,
    @JsonProperty("description") val description: String = "",
    @JsonProperty("available") val available: Boolean = true
)
