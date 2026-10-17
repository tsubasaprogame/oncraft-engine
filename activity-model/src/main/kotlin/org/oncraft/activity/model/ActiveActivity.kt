package org.oncraft.activity.model

import com.fasterxml.jackson.annotation.JsonCreator
import com.fasterxml.jackson.annotation.JsonProperty

/**
 * TD-21: активная Activity у конкретного игрока.
 * Хранится в PlayerState.activities.active.
 */
data class ActiveActivity @JsonCreator constructor(
    @JsonProperty("activityId") val activityId: String,
    @JsonProperty("currentStepId") val currentStepId: String,
    @JsonProperty("progress") val progress: Int = 0,
    @JsonProperty("startedAtTick") val startedAtTick: Long = 0L,
    @JsonProperty("registryVersion") val registryVersion: Int = 1,
    @JsonProperty("tracked") val tracked: Boolean = false,
    @JsonProperty("readyToTurnIn") val readyToTurnIn: Boolean = false,
    // TD-22-quest-corelib: прогресс квестовых шагов (напр. "stability" → 5).
    @JsonProperty("questStats") val questStats: Map<String, Int> = emptyMap(),
    @JsonProperty("questMode") val questMode: String? = null,
    // TD-119: прогресс ботов в social-действиях.
    // Map<botId, Map<statId, value>> — чтобы отличать "stability игрока" от "stability бота".
    @JsonProperty("botStats") val botStats: Map<String, Map<String, Int>> = emptyMap(),
) {
    init {
        require(activityId.isNotBlank()) { "ActiveActivity.activityId must not be blank" }
        require(currentStepId.isNotBlank()) { "ActiveActivity.currentStepId must not be blank" }
        require(progress >= 0) { "ActiveActivity.progress must be >= 0" }
    }
}
