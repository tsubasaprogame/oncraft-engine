package org.oncraft.activity.model

import com.fasterxml.jackson.annotation.JsonCreator
import com.fasterxml.jackson.annotation.JsonProperty

/**
 * TD-21: действие при завершении Step.
 *
 * Все поля опциональны — используются в зависимости от type.
 */
data class Action @JsonCreator constructor(
    @JsonProperty("type") val type: ActionType,
    // GIVE_CREDITS
    @JsonProperty("amount") val amount: Long = 0,
    // GIVE_ITEM
    @JsonProperty("itemId") val itemId: String? = null,
    @JsonProperty("count") val count: Int = 1,
    // ADD_REPUTATION
    @JsonProperty("factionId") val factionId: String? = null,
    @JsonProperty("delta") val delta: Int = 0,
    // UNLOCK_ACTIVITY
    @JsonProperty("activityId") val activityId: String? = null,
    // UNLOCK_FACILITY
    @JsonProperty("facilityId") val facilityId: String? = null,
    // SET_FLAG
    @JsonProperty("key") val key: String? = null,
    @JsonProperty("value") val value: String? = null,
    // PUBLISH_EVENT
    @JsonProperty("eventType") val eventType: String? = null,
    @JsonProperty("payload") val payload: Map<String, String> = emptyMap(),
    // SET_RESOURCE / ADD_RESOURCE (TD-121)
    @JsonProperty("resourceId") val resourceId: String? = null,
    @JsonProperty("resourceAmount") val resourceAmount: Int = 0,
    // NO_SLEEP (TD-123)
    @JsonProperty("threshold") val threshold: Int = 40,
    // STAT_ACTION (TD-120)
    @JsonProperty("statId") val statId: String? = null,
    @JsonProperty("multiplier") val multiplier: Int = 0,
    // ACTIVITY Фаза 2 (ADVANCE_DAY): целевой день. Null — текущий + 1.
    @JsonProperty("toDay") val toDay: Int? = null,
    // ACTIVITY Фаза 5 (ROLL_RANDOM): диапазон ролла и стабильный id ролла.
    //
    // `rollId` ОБЯЗАТЕЛЕН по смыслу: два ролла в одном шаге без
    // разных `rollId` дали бы одинаковый результат — игрок заметит это
    // как баг, а не как задумку. Валидатор проверяет непустоту.
    @JsonProperty("rollMin") val rollMin: Int = 1,
    @JsonProperty("rollMax") val rollMax: Int = 6,
    @JsonProperty("rollId") val rollId: String? = null,
)
