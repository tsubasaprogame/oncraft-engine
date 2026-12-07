package org.oncraft.activity.model

import com.fasterxml.jackson.annotation.JsonCreator
import com.fasterxml.jackson.annotation.JsonIgnore
import com.fasterxml.jackson.annotation.JsonProperty

data class Condition @JsonCreator constructor(
    @JsonProperty("type") val type: ConditionType,
    @JsonProperty("npcId") val npcId: String? = null,
    @JsonProperty("dialogueId") val dialogueId: String? = null,
    @JsonProperty("factionId") val factionId: String? = null,
    @JsonProperty("count") val count: Int = 1,
    @JsonProperty("systemId") val systemId: String? = null,
    @JsonProperty("planetId") val planetId: String? = null,
    @JsonProperty("facilityId") val facilityId: String? = null,
    @JsonProperty("itemId") val itemId: String? = null,
    @JsonProperty("ticks") val ticks: Long = 0,
    @JsonProperty("flag") val flag: String? = null,
    @JsonProperty("visitedStepId") val visitedStepId: String? = null,
    @JsonProperty("visitedMin") val visitedMin: Int = 0,
    @JsonProperty("visitedMax") val visitedMax: Int = Int.MAX_VALUE,
    @JsonProperty("locationId") val locationId: String? = null,
    @JsonProperty("targetId") val targetId: String? = null,
    @JsonProperty("requirePlayerKill") val requirePlayerKill: Boolean = false,
    @JsonProperty("npcRace") val npcRace: String? = null,
    @JsonProperty("npcArchetype") val npcArchetype: String? = null,
    @JsonProperty("npcHasHiddenMotive") val npcHasHiddenMotive: Boolean? = null,
    @JsonProperty("eventKind") val eventKind: String? = null,
    @JsonProperty("failureNextStepId") val failureNextStepId: String? = null,
) {
    @get:JsonIgnore
    val isChoice: Boolean get() = type == ConditionType.CHOICE

    fun visitCountMatches(count: Int): Boolean = count in visitedMin..visitedMax
}
