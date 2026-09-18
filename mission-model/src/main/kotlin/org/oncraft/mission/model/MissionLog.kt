package org.oncraft.mission.model

import com.fasterxml.jackson.annotation.JsonIgnore
import com.fasterxml.jackson.annotation.JsonProperty

/**
 * Журнал миссий игрока.
 */
data class MissionLog(
    @JsonProperty("active") val active: List<MissionState.Active> = emptyList(),
    @JsonProperty("completed") val completed: List<MissionState.Completed> = emptyList(),
    @JsonProperty("failed") val failed: List<MissionState.Failed> = emptyList()
) {
    @get:JsonIgnore
    val activeCount: Int get() = active.size

    @get:JsonIgnore
    val completedCount: Int get() = completed.size

    @get:JsonIgnore
    val failedCount: Int get() = failed.size

    @get:JsonIgnore
    val isEmpty: Boolean
        get() = active.isEmpty() && completed.isEmpty() && failed.isEmpty()

    fun findActive(missionId: String): MissionState.Active? =
        active.find { it.mission.id == missionId }

    fun isCompleted(missionId: String): Boolean =
        completed.any { it.mission.id == missionId }

    fun isActive(missionId: String): Boolean =
        active.any { it.mission.id == missionId }

    fun withActive(newActive: MissionState.Active): MissionLog {
        if (isActive(newActive.mission.id)) return this
        return copy(active = active + newActive)
    }

    fun updateActive(updated: MissionState.Active): MissionLog =
        copy(active = active.map {
            if (it.mission.id == updated.mission.id) updated else it
        })

    fun complete(missionId: String, tick: Long = 0): MissionLog {
        val state = findActive(missionId) ?: return this
        val newActive = active.filterNot { it.mission.id == missionId }
        return if (state.mission.repeatable) {
            copy(active = newActive)
        } else {
            copy(
                active = newActive,
                completed = completed + MissionState.Completed(state.mission, tick)
            )
        }
    }

    fun fail(missionId: String, reason: String): MissionLog {
        val state = findActive(missionId) ?: return this
        return copy(
            active = active.filterNot { it.mission.id == missionId },
            failed = failed + MissionState.Failed(state.mission, reason)
        )
    }

    companion object {
        val EMPTY = MissionLog()
    }
}
