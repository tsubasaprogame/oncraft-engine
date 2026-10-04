package org.oncraft.market.model

import com.fasterxml.jackson.annotation.JsonCreator
import com.fasterxml.jackson.annotation.JsonProperty

data class Market @JsonCreator constructor(
    @JsonProperty("facilityId") val facilityId: String,
    @JsonProperty("factionId") val factionId: String? = null,
    @JsonProperty("sellMultiplier") val sellMultiplier: Float = 0.5f,
    @JsonProperty("tabs") val tabs: List<MarketTab> = emptyList()
)