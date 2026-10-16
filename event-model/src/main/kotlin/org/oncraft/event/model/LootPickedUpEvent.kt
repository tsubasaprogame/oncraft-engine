package org.oncraft.event.model

import com.fasterxml.jackson.annotation.JsonCreator
import com.fasterxml.jackson.annotation.JsonProperty
import org.oncraft.item.model.ItemInstance

/**
 * TD-22c: игрок подобрал лут cargo-grabber'ом.
 * Публикует SystemSession, ловит SessionSlices, кладёт items в inventory.
 */
data class LootPickedUpEvent @JsonCreator constructor(
    @JsonProperty("eventId") override val eventId: String,
    @JsonProperty("timestampMs") override val timestampMs: Long,
    @JsonProperty("systemId") val systemId: String,
    @JsonProperty("playerShipId") val playerShipId: String,
    @JsonProperty("items") val items: List<ItemInstance>,
) : GameEvent
