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

    companion object {
        val EMPTY = ActivityState()
    }
}
