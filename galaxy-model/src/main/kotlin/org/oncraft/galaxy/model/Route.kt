package org.oncraft.galaxy.model

import com.fasterxml.jackson.annotation.JsonCreator
import com.fasterxml.jackson.annotation.JsonProperty

data class Route @JsonCreator constructor(
    @JsonProperty val id: String,
    @JsonProperty val fromSystemId: String,
    @JsonProperty val toSystemId: String,
    @JsonProperty val distance: Double,
    @JsonProperty val fuelCost: Int
)
