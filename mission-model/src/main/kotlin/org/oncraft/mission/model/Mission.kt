package org.oncraft.mission.model

import com.fasterxml.jackson.annotation.JsonIgnore
import com.fasterxml.jackson.annotation.JsonProperty

/**
 * Определение миссии.
 *
 * giverSystemId / giverPlanetId / giverFacilityId — где взять.
 * returnToGiver — нужно ли возвращаться к гейзеру для сдачи.
 */
data class Mission(
    @JsonProperty("id") val id: String,
    @JsonProperty("title") val title: String,
    @JsonProperty("description") val description: String = "",
    @JsonProperty("giverSystemId") val giverSystemId: String = "",
    @JsonProperty("giverPlanetId") val giverPlanetId: String = "",
    @JsonProperty("giverFacilityId") val giverFacilityId: String = "",
    @JsonProperty("prerequisites") val prerequisites: List<MissionPrerequisite> = emptyList(),
    @JsonProperty("objectives") val objectives: List<MissionObjective>,
    @JsonProperty("reward") val reward: MissionReward = MissionReward(),
    @JsonProperty("returnToGiver") val returnToGiver: Boolean = true,
    @JsonProperty("repeatable") val repeatable: Boolean = false
) {
    init {
        require(id.isNotBlank()) { "id must not be blank" }
        require(title.isNotBlank()) { "title must not be blank" }
        require(objectives.isNotEmpty()) { "objectives must not be empty" }
    }

    @get:JsonIgnore
    val isContract: Boolean get() = repeatable

    @get:JsonIgnore
    val isStory: Boolean get() = !repeatable

    @get:JsonIgnore
    val objectiveCount: Int get() = objectives.size
}
