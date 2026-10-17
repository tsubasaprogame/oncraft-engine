package org.oncraft.stat.model

import com.fasterxml.jackson.annotation.JsonProperty

/**
 * Схема параметров одной игры или квеста.
 *
 * Знает: какие параметры, какие пороги, какие активны.
 * Не знает: конкретные значения (они в questStats у вызывающего).
 *
 * Методы доступа возвращают null, не крашат. Отсутствие spec —
 * конфиг-ошибка, ловится в StatConfig.validate().
 *
 * teamThresholds: players → Σ. Порог для 1/2/3/4 игроков.
 */
data class StatSchema(
    @JsonProperty("parameters") val parameters: List<StatParameterSpec>,
    @JsonProperty("active") val active: Set<StatId>,
    @JsonProperty("defaultThreshold") val defaultThreshold: Int,
    @JsonProperty("defaultPersonalFailBelow") val defaultPersonalFailBelow: Int,
    @JsonProperty("skewedMin") val skewedMin: Int,
    @JsonProperty("skewedMax") val skewedMax: Int,
    @JsonProperty("teamThresholds") val teamThresholds: Map<Int, Int>
) {
    /** Найти spec параметра. null — если нет. */
    fun findParameter(id: StatId): StatParameterSpec? =
        parameters.firstOrNull { it.id == id }

    /** Активные параметры в порядке displayOrder. Без null-ов. */
    fun activeParameters(): List<StatParameterSpec> =
        active.mapNotNull { findParameter(it) }
            .sortedBy { it.displayOrder }

    /** Активные параметры, видимые игроку с указанного дня. */
    fun visibleFrom(day: Int): List<StatParameterSpec> =
        activeParameters().filter { it.visibleFromDay <= day }

    /** Порог параметра: локальный или из схемы. */
    fun thresholdOf(id: StatId): Int =
        findParameter(id)?.threshold ?: defaultThreshold

    /** Личный провал параметра: локальный или из схемы. */
    fun failBelowOf(id: StatId): Int =
        findParameter(id)?.personalFailBelow ?: defaultPersonalFailBelow

    /** Командный порог. null — если не задан для N игроков. */
    fun teamThreshold(players: Int): Int? =
        teamThresholds[players]
}
