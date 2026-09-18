package org.oncraft.mission.model

import com.fasterxml.jackson.annotation.JsonCreator
import com.fasterxml.jackson.annotation.JsonProperty
import com.fasterxml.jackson.annotation.JsonSubTypes
import com.fasterxml.jackson.annotation.JsonTypeInfo

/**
 * Условие, при котором миссия появляется у гейзера.
 */
@JsonTypeInfo(
    use = JsonTypeInfo.Id.NAME,
    include = JsonTypeInfo.As.PROPERTY,
    property = "kind"
)
@JsonSubTypes(
    JsonSubTypes.Type(value = MissionPrerequisite.HasItem::class, name = "has_item"),
    JsonSubTypes.Type(value = MissionPrerequisite.HasReputation::class, name = "has_reputation"),
    JsonSubTypes.Type(value = MissionPrerequisite.CompletedMission::class, name = "completed_mission")
)
sealed interface MissionPrerequisite {

    data class HasItem @JsonCreator constructor(
        @JsonProperty("templateId") val templateId: String,
        @JsonProperty("count") val count: Int = 1
    ) : MissionPrerequisite

    data class HasReputation @JsonCreator constructor(
        @JsonProperty("factionId") val factionId: String,
        @JsonProperty("minValue") val minValue: Int
    ) : MissionPrerequisite

    data class CompletedMission @JsonCreator constructor(
        @JsonProperty("missionId") val missionId: String
    ) : MissionPrerequisite
}
