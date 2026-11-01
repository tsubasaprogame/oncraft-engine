package org.oncraft.player.model

import com.fasterxml.jackson.annotation.JsonIgnore
import com.fasterxml.jackson.annotation.JsonProperty

/**
 * Журнал миссий игрока (standalone — без mission-model).
 * 
 * После удаления :mission-model — упрощённая версия.
 * Миссии больше не используются (переход на Activity system).
 */
data class MissionLog(
    @JsonProperty("active") val active: List<String> = emptyList(),
    @JsonProperty("completed") val completed: List<String> = emptyList(),
    @JsonProperty("failed") val failed: List<String> = emptyList()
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

    companion object {
        val EMPTY = MissionLog()
    }
}
