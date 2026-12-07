package org.oncraft.event.model

import com.fasterxml.jackson.annotation.JsonCreator
import com.fasterxml.jackson.annotation.JsonProperty

/**
 * TD-21: price changed (market dynamics, TD-22/23).
 */
data class MarketPriceChangedEvent @JsonCreator constructor(
    @JsonProperty("eventId") override val eventId: String,
    @JsonProperty("timestampMs") override val timestampMs: Long,
    @JsonProperty("facilityId") val facilityId: String,
    @JsonProperty("itemId") val itemId: String,
    @JsonProperty("oldPrice") val oldPrice: Long,
    @JsonProperty("newPrice") val newPrice: Long,
) : GameEvent
