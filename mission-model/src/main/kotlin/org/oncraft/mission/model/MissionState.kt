package org.oncraft.mission.model

import com.fasterxml.jackson.annotation.JsonCreator
import com.fasterxml.jackson.annotation.JsonIgnore
import com.fasterxml.jackson.annotation.JsonProperty
import com.fasterxml.jackson.annotation.JsonSubTypes
import com.fasterxml.jackson.annotation.JsonTypeInfo

/**
 * Состояние миссии у игрока.
 */
@JsonTypeInfo(
    use = JsonTypeInfo.Id.NAME,
    include = JsonTypeInfo.As.PROPERTY,
    property = "status"
)
@JsonSubTypes(
    JsonSubTypes.Type(value = MissionState.Active::class, name = "active"),
    JsonSubTypes.Type(value = MissionState.Completed::class, name = "completed"),
    JsonSubTypes.Type(value = MissionState.Failed::class, name = "failed")
)
sealed interface MissionState {
    val mission: Mission

    @get:JsonIgnore
    val isActive: Boolean get() = this is Active

    @get:JsonIgnore
    val isCompleted: Boolean get() = this is Completed

    data class Active @JsonCreator constructor(
        @JsonProperty("mission") override val mission: Mission
    ) : MissionState {
        @get:JsonIgnore
        val allObjectivesDone: Boolean
            get() = mission.objectives.all { it.done }

        @get:JsonIgnore
        val nextObjective: MissionObjective?
            get() = mission.objectives.firstOrNull { !it.done }

        @get:JsonIgnore
        val progressPercent: Int
            get() = if (mission.objectives.isEmpty()) 100
                    else mission.objectives.count { it.done } * 100 / mission.objectives.size

        fun markObjectiveDone(objectiveId: String): Active {
            val updated = mission.objectives.map { obj ->
                if (obj.id == objectiveId && !obj.done) obj.markDone() else obj
            }
            return copy(mission = mission.copy(objectives = updated))
        }

        fun markQuestObjectiveDone(questId: String): Active {
            val updated = mission.objectives.map { obj ->
                when {
                    obj is MissionObjective.CompleteQuest && obj.questId == questId && !obj.done ->
                        obj.markDone()
                    obj is MissionObjective.CompleteQuestChain
                        && obj.questIds.contains(questId)
                        && !obj.done
                        && allChainQuestsDone(obj, questId) ->
                        obj.markDone()
                    else -> obj
                }
            }
            return copy(mission = mission.copy(objectives = updated))
        }

        private fun allChainQuestsDone(
            chain: MissionObjective.CompleteQuestChain,
            lastCompleted: String
        ): Boolean {
            val index = chain.questIds.indexOf(lastCompleted)
            return index == chain.questIds.size - 1
        }
    }

    data class Completed @JsonCreator constructor(
        @JsonProperty("mission") override val mission: Mission,
        @JsonProperty("completedAtTick") val completedAtTick: Long = 0
    ) : MissionState

    data class Failed @JsonCreator constructor(
        @JsonProperty("mission") override val mission: Mission,
        @JsonProperty("reason") val reason: String
    ) : MissionState
}
