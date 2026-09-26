package org.oncraft.space.model

import com.fasterxml.jackson.annotation.JsonProperty
import org.oncraft.core.asset.AssetRef
import org.oncraft.entity.model.Coordinates

data class AsteroidField(
    @JsonProperty("id") val id: String,
    @JsonProperty("center") val center: Coordinates,
    @JsonProperty("radius") val radius: Int = 200,
    @JsonProperty("dangerLevel") val dangerLevel: Int = 1,
    @JsonProperty("image") val image: AssetRef? = null
)
