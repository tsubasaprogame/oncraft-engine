package org.oncraft.market.model

import com.fasterxml.jackson.annotation.JsonCreator
import com.fasterxml.jackson.annotation.JsonProperty

data class MarketOffer @JsonCreator constructor(
    @JsonProperty("kind") val kind: MarketKind,
    @JsonProperty("templateId") val templateId: String,
    @JsonProperty("price") val price: Long,
    @JsonProperty("stock") val stock: Int? = null,
    @JsonProperty("minTier") val minTier: String? = null
)