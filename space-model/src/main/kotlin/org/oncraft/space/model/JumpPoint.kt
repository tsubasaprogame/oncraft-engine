package org.oncraft.space.model

import com.fasterxml.jackson.annotation.JsonProperty
import org.oncraft.entity.model.Coordinates

data class JumpPoint(
    @JsonProperty("id") val id: String,
    @JsonProperty("targetSystemId") val targetSystemId: String,
    @JsonProperty("coordinates") val coordinates: Coordinates,
    @JsonProperty("radius") val radius: Int = 20
)
