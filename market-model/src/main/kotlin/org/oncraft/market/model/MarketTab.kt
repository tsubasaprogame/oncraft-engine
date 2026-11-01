package org.oncraft.market.model

import com.fasterxml.jackson.annotation.JsonCreator
import com.fasterxml.jackson.annotation.JsonProperty

data class MarketTab @JsonCreator constructor(
    @JsonProperty("id") val id: String,
    @JsonProperty("labelKey") val labelKey: String,
    @JsonProperty("minTier") val minTier: String? = null,
    @JsonProperty("offers") val offers: List<MarketOffer> = emptyList()
)