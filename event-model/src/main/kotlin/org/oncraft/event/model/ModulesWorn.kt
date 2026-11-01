package org.oncraft.event.model

import com.fasterxml.jackson.annotation.JsonCreator
import com.fasterxml.jackson.annotation.JsonProperty

/**
 * Износ модулей за боевой ход или от боевого попадания.
 *
 * `SystemSession` публикует износ форсажа (`allocation > 100`), а `CombatEngine` —
 * урон одному выбранному instance-backed модулю фактической цели. Слой сессии
 * не владеет инвентарём игрока — он сообщает, какие слоты пострадали, а
 * `SessionSlices` применяет износ к `ItemInstance.durability`.
 *
 * `ModulesWorn` вместо прямого изменения состояния выбран сознательно:
 * сессия знает позицию модуля, но не его инстанс в инвентаре.
 */
data class ModulesWorn @JsonCreator constructor(
    @JsonProperty("eventId") override val eventId: String,
    @JsonProperty("timestampMs") override val timestampMs: Long,
    @JsonProperty("shipId") val shipId: String,
    @JsonProperty("systemId") val systemId: String,
    @JsonProperty("slotIndexes") val slotIndexes: List<Int>,
    @JsonProperty("wearPerModule") val wearPerModule: Int = 1,
    @JsonProperty("tick") val tick: Long = 0L,
) : GameEvent
