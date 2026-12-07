package org.oncraft.template.model

import com.fasterxml.jackson.annotation.JsonCreator
import com.fasterxml.jackson.annotation.JsonProperty

/**
 * Диапазон значений для генерации при спавне.
 * Если min == max — фиксированное значение.
 */
data class StatRange @JsonCreator constructor(
    @JsonProperty("min") val min: Int,
    @JsonProperty("max") val max: Int
) {
    init {
        require(min <= max) { "min ($min) > max ($max)" }
    }

    fun roll(random: kotlin.random.Random = kotlin.random.Random.Default): Int =
        if (min == max) min else random.nextInt(min, max + 1)

    companion object {
        fun fixed(value: Int) = StatRange(value, value)
    }
}
