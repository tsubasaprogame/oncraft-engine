package org.oncraft.save.model.stubs

import com.fasterxml.jackson.annotation.JsonCreator
import com.fasterxml.jackson.annotation.JsonProperty

/**
 * Snapshot мультиплеерного состояния для save.
 * Полная структура MultiplayerState может меняться — здесь стабильный плоский DTO.
 */
data class MultiplayerSnapshot @JsonCreator constructor(
    @JsonProperty("mode") val mode: String = "SINGLE",
    @JsonProperty("players") val players: List<PlayerSnapshot> = emptyList(),
    @JsonProperty("currentTurnPlayerId") val currentTurnPlayerId: String? = null,
    @JsonProperty("turnNumber") val turnNumber: Int = 1,
    @JsonProperty("initiative") val initiative: List<InitiativeSnapshot> = emptyList(),
    @JsonProperty("currentInitiativeIndex") val currentInitiativeIndex: Int = 0,
    @JsonProperty("paused") val paused: Boolean = true,
    @JsonProperty("roundNumber") val roundNumber: Int = 1,
    @JsonProperty("waitingForPlayerIds") val waitingForPlayerIds: List<String> = emptyList(),
    @JsonProperty("submittedPlayerIds") val submittedPlayerIds: List<String> = emptyList(),
    @JsonProperty("localPlayerId") val localPlayerId: String = ""
)

data class PlayerSnapshot @JsonCreator constructor(
    @JsonProperty("id") val id: String,
    @JsonProperty("name") val name: String,
    @JsonProperty("isHost") val isHost: Boolean = false,
    @JsonProperty("isMaster") val isMaster: Boolean = false
)

data class InitiativeSnapshot @JsonCreator constructor(
    @JsonProperty("playerId") val playerId: String,
    @JsonProperty("roll") val roll: Int,
    @JsonProperty("order") val order: Int
)
