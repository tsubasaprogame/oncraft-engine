package org.oncraft.multiplayer.model

import com.fasterxml.jackson.annotation.JsonCreator
import com.fasterxml.jackson.annotation.JsonProperty

data class PlayerRef @JsonCreator constructor(
    @JsonProperty("id") val id: String,
    @JsonProperty("name") val name: String,
    @JsonProperty("isHost") val isHost: Boolean = false,
    @JsonProperty("isMaster") val isMaster: Boolean = false,   // для BG3 = DM
    @JsonProperty("connected") val connected: Boolean = true
)
