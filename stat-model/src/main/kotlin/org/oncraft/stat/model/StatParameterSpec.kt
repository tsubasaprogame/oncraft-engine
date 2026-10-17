package org.oncraft.stat.model

import com.fasterxml.jackson.annotation.JsonProperty

/**
 * Описание постоянного параметра.
 *
 * Числа приходят из конфига. Пороги могут быть локальными (threshold,
 * personalFailBelow) или браться из StatSchema.defaultThreshold /
 * defaultPersonalFailBelow, если здесь null.
 *
 * visibleFromDay управляет онбордингом: параметр скрыт от игрока
 * до указанного дня (см. Layout v0.4).
 */
data class StatParameterSpec(
    @JsonProperty("id") val id: StatId,
    @JsonProperty("name") val name: String,
    @JsonProperty("icon") val icon: String,
    @JsonProperty("displayOrder") val displayOrder: Int,
    @JsonProperty("start") val start: Int,
    @JsonProperty("threshold") val threshold: Int? = null,
    @JsonProperty("personalFailBelow") val personalFailBelow: Int? = null,
    @JsonProperty("visibleFromDay") val visibleFromDay: Int = 1
)
