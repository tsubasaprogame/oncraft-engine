package org.oncraft.activity.model

import com.fasterxml.jackson.annotation.JsonProperty

/**
 * Правила ставки (bid).
 *
 * Вариант C: только то, чего НЕТ в SocialConfig.
 *   start           — стартовое значение
 *   min             — нижняя граница
 *   finalSpendCost  — сколько ставки потратить в финале
 *   finalSpendGain  — сколько к параметру получить
 *   hoarderPenalties — штрафы к следующему квесту за накопление
 *
 * Помощь/ложь/кража уже описаны в SocialConfig.cost.deltas.
 * Дублировать их здесь — два источника правды.
 */
data class BidSpec(
    @JsonProperty("start") val start: Int = 20,
    @JsonProperty("min") val min: Int = 0,
    @JsonProperty("finalSpendCost") val finalSpendCost: Int = -5,
    @JsonProperty("finalSpendGain") val finalSpendGain: Int = 5,
    @JsonProperty("hoarderPenalties") val hoarderPenalties: List<HoarderPenalty> = emptyList()
)

/**
 * Штраф за накопление ставки (hoarder).
 *
 * Движок выбирает максимальный minBid <= currentBid.
 * Например: bid=45 → penalty=-5 (попадает в 30..50).
 *           bid=100 → penalty=-15 (последний порог).
 */
data class HoarderPenalty(
    @JsonProperty("minBid") val minBid: Int,
    @JsonProperty("penalty") val penalty: Int
)
