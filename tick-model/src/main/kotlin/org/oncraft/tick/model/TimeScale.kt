package org.oncraft.tick.model

import com.fasterxml.jackson.annotation.JsonCreator
import com.fasterxml.jackson.annotation.JsonValue

/**
 * Скорость автопрокрутки тиков.
 * 1.0 = 1 тик в секунду.
 *
 * Сериализуется в JSON как число (0.5, 1.0, 2.0).
 */
@ConsistentCopyVisibility
data class TimeScale private constructor(
    @get:JsonValue val value: Double
) {
    init {
        require(value > 0.0) { "TimeScale must be > 0, got $value" }
        require(value <= 100.0) { "TimeScale too large: $value (max 100.0)" }
    }

    companion object {
        val PAUSED = TimeScale(0.01)
        val SLOW = TimeScale(0.5)
        val NORMAL = TimeScale(1.0)
        val FAST = TimeScale(2.0)
        val VERY_FAST = TimeScale(5.0)

        @JvmStatic
        @JsonCreator
        fun of(value: Double): TimeScale = TimeScale(value)
    }

    override fun toString(): String = "$value"
}
