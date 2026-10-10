package org.oncraft.world.model

import com.fasterxml.jackson.annotation.JsonCreator
import com.fasterxml.jackson.annotation.JsonProperty

/**
 * TD-79b: где именно находится ангар NPC.
 *
 * Минимальная модель — без типа объекта. Тип (станция/планета/луна) резолвится
 * через [org.oncraft.space.model.StarSystem] по [objectId] при необходимости.
 * Один источник правды.
 *
 * Правило: объект имеет ангар ⟺ у него есть facility типа
 * [org.oncraft.space.model.FacilityType.SPACEPORT].
 */
data class HangarLocation @JsonCreator constructor(
    @JsonProperty("objectId") val objectId: String,
    @JsonProperty("systemId") val systemId: String
) {
    init {
        require(objectId.isNotBlank()) { "hangar objectId must not be blank" }
        require(systemId.isNotBlank()) { "hangar systemId must not be blank" }
    }
}
