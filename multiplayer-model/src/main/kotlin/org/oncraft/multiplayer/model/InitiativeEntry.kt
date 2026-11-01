package org.oncraft.multiplayer.model

import com.fasterxml.jackson.annotation.JsonCreator
import com.fasterxml.jackson.annotation.JsonProperty

data class InitiativeEntry @JsonCreator constructor(
    @JsonProperty("playerId") val playerId: String,
    @JsonProperty("roll") val roll: Int,
    @JsonProperty("order") val order: Int
)
