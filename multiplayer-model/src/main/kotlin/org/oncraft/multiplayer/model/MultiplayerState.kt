package org.oncraft.multiplayer.model

import com.fasterxml.jackson.annotation.JsonCreator
import com.fasterxml.jackson.annotation.JsonProperty
import com.fasterxml.jackson.annotation.JsonSubTypes
import com.fasterxml.jackson.annotation.JsonTypeInfo

@JsonTypeInfo(
    use = JsonTypeInfo.Id.NAME,
    include = JsonTypeInfo.As.PROPERTY,
    property = "type"
)
@JsonSubTypes(
    JsonSubTypes.Type(value = MultiplayerState.Single::class, name = "single"),
    JsonSubTypes.Type(value = MultiplayerState.TurnBased::class, name = "turn_based"),
    JsonSubTypes.Type(value = MultiplayerState.Bg3::class, name = "bg3"),
    JsonSubTypes.Type(value = MultiplayerState.Async::class, name = "async")
)
sealed interface MultiplayerState {
    val players: List<PlayerRef>
    val localPlayerId: String

    data class Single @JsonCreator constructor(
        @JsonProperty("players") override val players: List<PlayerRef>,
        @JsonProperty("localPlayerId") override val localPlayerId: String
    ) : MultiplayerState

    data class TurnBased @JsonCreator constructor(
        @JsonProperty("players") override val players: List<PlayerRef>,
        @JsonProperty("localPlayerId") override val localPlayerId: String,
        @JsonProperty("currentTurnPlayerId") val currentTurnPlayerId: String,
        @JsonProperty("turnNumber") val turnNumber: Int = 1,
        @JsonProperty("turnOrder") val turnOrder: List<String> = emptyList()
    ) : MultiplayerState

    data class Bg3 @JsonCreator constructor(
        @JsonProperty("players") override val players: List<PlayerRef>,
        @JsonProperty("localPlayerId") override val localPlayerId: String,
        @JsonProperty("initiative") val initiative: List<InitiativeEntry> = emptyList(),
        @JsonProperty("currentInitiativeIndex") val currentInitiativeIndex: Int = 0,
        @JsonProperty("paused") val paused: Boolean = true,
        @JsonProperty("roundNumber") val roundNumber: Int = 1
    ) : MultiplayerState

    data class Async @JsonCreator constructor(
        @JsonProperty("players") override val players: List<PlayerRef>,
        @JsonProperty("localPlayerId") override val localPlayerId: String,
        @JsonProperty("waitingForPlayerIds") val waitingForPlayerIds: List<String> = emptyList(),
        @JsonProperty("submittedPlayerIds") val submittedPlayerIds: List<String> = emptyList(),
        @JsonProperty("turnNumber") val turnNumber: Int = 1
    ) : MultiplayerState
}
