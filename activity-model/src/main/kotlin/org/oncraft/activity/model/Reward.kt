package org.oncraft.activity.model

import com.fasterxml.jackson.annotation.JsonCreator
import com.fasterxml.jackson.annotation.JsonIgnore
import com.fasterxml.jackson.annotation.JsonProperty

/**
 * TD-21: награда за завершение Activity.
 * Полный список — кредиты, предметы, репутация, разблокировки, цепочки.
 */
data class Reward @JsonCreator constructor(
    @JsonProperty("credits") val credits: Long = 0,
    @JsonProperty("items") val items: List<ItemReward> = emptyList(),
    @JsonProperty("reputation") val reputation: Map<String, Int> = emptyMap(),
    @JsonProperty("unlocks") val unlocks: List<String> = emptyList(),
    @JsonProperty("nextActivities") val nextActivities: List<String> = emptyList(),
) {
    @get:JsonIgnore
    val isEmpty: Boolean
        get() = credits == 0L && items.isEmpty() &&
            reputation.isEmpty() && unlocks.isEmpty() &&
            nextActivities.isEmpty()

    companion object {
        val EMPTY = Reward()
    }
}

/**
 * TD-22-quest-corelib: упрощённая награда для finale-спецификаций.
 * Аналог Reward, но без nextActivities (финал — конец цепочки).
 */
data class RewardSpec @JsonCreator constructor(
    @JsonProperty("credits") val credits: Long = 0,
    @JsonProperty("items") val items: List<ItemReward> = emptyList(),
    @JsonProperty("reputation") val reputation: Map<String, Int> = emptyMap(),
) {
    companion object {
        val EMPTY = RewardSpec()
    }
}
