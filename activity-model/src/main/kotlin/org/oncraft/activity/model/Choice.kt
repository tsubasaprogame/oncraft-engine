package org.oncraft.activity.model

import com.fasterxml.jackson.annotation.JsonCreator
import com.fasterxml.jackson.annotation.JsonProperty

/**
 * TD-21: выбор игрока в Step (для ветвлений).
 */
data class Choice @JsonCreator constructor(
    @JsonProperty("id") val id: String,
    @JsonProperty("text") val text: String,
    @JsonProperty("nextStepId") val nextStepId: String? = null,
    // TD-22-quest-corelib: actions при выборе (напр. SET_FLAG для author-line).
    @JsonProperty("onComplete") val onComplete: List<Action> = emptyList(),
)
