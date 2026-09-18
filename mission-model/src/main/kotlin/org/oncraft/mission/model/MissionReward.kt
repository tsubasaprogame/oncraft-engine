package org.oncraft.mission.model

import com.fasterxml.jackson.annotation.JsonIgnore
import com.fasterxml.jackson.annotation.JsonProperty

/**
 * Награда за выполнение миссии.
 */
data class MissionReward(
    @JsonProperty("credits") val credits: Long = 0,
    @JsonProperty("items") val items: List<String> = emptyList(),
    @JsonProperty("reputation") val reputation: Map<String, Int> = emptyMap()
) {
    @get:JsonIgnore
    val isEmpty: Boolean
        get() = credits == 0L && items.isEmpty() && reputation.isEmpty()
}
