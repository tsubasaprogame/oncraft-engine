package org.oncraft.activity.model

import com.fasterxml.jackson.annotation.JsonCreator
import com.fasterxml.jackson.annotation.JsonIgnore
import com.fasterxml.jackson.annotation.JsonProperty

/**
 * TD-21: состояние Activities игрока.
 * Хранится в PlayerState. Per-player.
 */
data class ActivityState @JsonCreator constructor(
    @JsonProperty("active") val active: Map<String, ActiveActivity> = emptyMap(),
    @JsonProperty("completed") val completed: Set<String> = emptySet(),
    @JsonProperty("version") val version: Long = 0L,
) {
    @get:JsonIgnore
    val isEmpty: Boolean get() = active.isEmpty() && completed.isEmpty()

    fun findActive(activityId: String): ActiveActivity? = active[activityId]

    fun isActive(activityId: String): Boolean = active.containsKey(activityId)

    fun isCompleted(activityId: String): Boolean = activityId in completed

    fun withActive(a: ActiveActivity): ActivityState =
        copy(active = active + (a.activityId to a))

    fun withoutActive(activityId: String): ActivityState =
        copy(active = active - activityId)

    fun withCompleted(activityId: String): ActivityState =
        copy(
            active = active - activityId,
            completed = completed + activityId,
        )

    /**
     * TD-21.1: переключить track у активной Activity.
     * Если activity не активна — noop.
     */
    fun toggleTracked(activityId: String): ActivityState {
        val a = active[activityId] ?: return this
        return copy(active = active + (activityId to a.copy(tracked = !a.tracked)))
    }

    /**
     * TD-21.1: список tracked Activities, отсортированный по startedAtTick
     * (старые первыми — как в Скайриме).
     */
    @get:JsonIgnore
    val trackedIds: List<String>
        get() = active.values
            .filter { it.tracked }
            .sortedBy { it.startedAtTick }
            .map { it.activityId }

    /**
     * TD-21.6: пометить Activity как готовую к сдаче.
     * Используется на последнем step, если returnToGiver = true.
     */
    fun markReadyToTurnIn(activityId: String): ActivityState {
        val a = active[activityId] ?: return this
        return copy(active = active + (activityId to a.copy(readyToTurnIn = true)))
    }

    @get:JsonIgnore
    val readyToTurnInIds: List<String>
        get() = active.values
            .filter { it.readyToTurnIn }
            .map { it.activityId }

    companion object {
        val EMPTY = ActivityState()
    }
}
