package org.oncraft.galaxy.model

import com.fasterxml.jackson.annotation.JsonCreator
import com.fasterxml.jackson.annotation.JsonProperty

data class Galaxy @JsonCreator constructor(
    @JsonProperty val id: String,
    @JsonProperty val title: String,
    @JsonProperty val startSystemId: String,
    @JsonProperty val startFuel: Int = 20,
    @JsonProperty val systems: Map<String, StarSystem>,
    @JsonProperty val routes: List<Route>
)
