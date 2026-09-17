package org.oncraft.blueprint.model

import com.fasterxml.jackson.annotation.JsonProperty

/**
 * Запись в таблице лута.
 *
 * min/max — диапазон количества (если count = null).
 * count — строка вида "5-15" (альтернатива min/max).
 * chance — вероятность выпадения (0.0 - 1.0, default 1.0).
 */
data class LootEntry(
    @JsonProperty("templateId") val templateId: String,
    @JsonProperty("min") val min: Int = 0,
    @JsonProperty("max") val max: Int = 0,
    @JsonProperty("count") val count: String? = null,
    @JsonProperty("chance") val chance: Double = 1.0
) {
    init {
        require(chance in 0.0..1.0) {
            "chance must be in [0.0, 1.0], got $chance"
        }
    }
}
