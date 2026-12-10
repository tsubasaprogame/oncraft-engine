package org.oncraft.event.model

import com.fasterxml.jackson.annotation.JsonCreator
import com.fasterxml.jackson.annotation.JsonProperty

/**
 * TD-21: игрок посмотрел цену на товар.
 * Нужно для LLM-директора — понять, что игрок ищет.
 */
data class PriceViewedEvent @JsonCreator constructor(
    @JsonProperty("eventId") override val eventId: String,
    @JsonProperty("timestampMs") override val timestampMs: Long,
    @JsonProperty("playerId") val playerId: String,
    @JsonProperty("itemId") val itemId: String,
    @JsonProperty("price") val price: Long,
    @JsonProperty("facilityId") val facilityId: String,
) : GameEvent
