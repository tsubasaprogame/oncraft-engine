package org.oncraft.event.model

import com.fasterxml.jackson.annotation.JsonCreator
import com.fasterxml.jackson.annotation.JsonProperty

data class DialogueChoiceMadeEvent @JsonCreator constructor(
    @JsonProperty("eventId") override val eventId: String,
    @JsonProperty("timestampMs") override val timestampMs: Long,
    @JsonProperty("playerId") val playerId: String,
    @JsonProperty("npcId") val npcId: String,
    @JsonProperty("dialogueId") val dialogueId: String,
    @JsonProperty("choiceId") val choiceId: String,
    @JsonProperty("nodeId") val nodeId: String,
) : GameEvent
