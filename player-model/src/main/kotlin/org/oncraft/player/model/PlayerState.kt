package org.oncraft.player.model

import com.fasterxml.jackson.annotation.JsonCreator
import com.fasterxml.jackson.annotation.JsonSubTypes
import com.fasterxml.jackson.annotation.JsonTypeInfo
import com.fasterxml.jackson.annotation.JsonProperty
import org.oncraft.inventory.model.Inventory

@JsonTypeInfo(
    use = JsonTypeInfo.Id.NAME,
    include = JsonTypeInfo.As.PROPERTY,
    property = "type"
)
@JsonSubTypes(
    JsonSubTypes.Type(value = PlayerState.Active::class, name = "active")
)
sealed interface PlayerState {
    val playerId: String
    val name: String
    val credits: Long
    val inventory: Inventory
    val reputation: Map<String, Int>
    val shipId: String
    val version: Long
    val locale: String

    data class Active @JsonCreator constructor(
        @JsonProperty("playerId") override val playerId: String,
        @JsonProperty("name") override val name: String,
        @JsonProperty("credits") override val credits: Long,
        @JsonProperty("inventory") override val inventory: Inventory,
        @JsonProperty("reputation") override val reputation: Map<String, Int>,
        @JsonProperty("shipId") override val shipId: String,
        @JsonProperty("version") override val version: Long,
        @JsonProperty("locale") override val locale: String = "en"
    ) : PlayerState
}
