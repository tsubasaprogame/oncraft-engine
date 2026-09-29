package org.oncraft.event.model

import com.fasterxml.jackson.annotation.JsonCreator
import com.fasterxml.jackson.annotation.JsonProperty

data class ItemBoughtEvent @JsonCreator constructor(
    @JsonProperty("eventId") override val eventId: String,
    @JsonProperty("timestampMs") override val timestampMs: Long,
    @JsonProperty("playerId") val playerId: String,
    @JsonProperty("itemId") val itemId: String,
    @JsonProperty("count") val count: Int,
    @JsonProperty("totalPrice") val totalPrice: Long,
    @JsonProperty("facilityId") val facilityId: String,
) : GameEvent
