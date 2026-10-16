package org.oncraft.system.state

import com.fasterxml.jackson.annotation.JsonCreator
import com.fasterxml.jackson.annotation.JsonProperty
import org.oncraft.item.model.ItemInstance

/**
 * TD-22c: плавающий в космосе лут. Появляется при уничтожении корабля.
 * Подбирается кораблём с CARGO_GRABBER-модулем через RMB-клик.
 *
 * Пулится (pull-animation) — двигается к кораблю, пока в его grabRadius.
 * При dist < PICKUP_DISTANCE — items уходят в inventory, LootDrop удаляется.
 */
data class LootDrop @JsonCreator constructor(
    @JsonProperty("id") val id: String,
    @JsonProperty("systemId") val systemId: String,
    @JsonProperty("x") val x: Float,
    @JsonProperty("y") val y: Float,
    @JsonProperty("items") val items: List<ItemInstance> = emptyList(),
    @JsonProperty("originShipId") val originShipId: String? = null,
)
