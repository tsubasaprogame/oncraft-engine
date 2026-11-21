package org.oncraft.space.model

import com.fasterxml.jackson.annotation.JsonProperty
import org.oncraft.entity.model.Coordinates
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

/**
 * Круговая орбита. Позиция вычисляется детерминированно из tick.
 * Никакого состояния — только параметры. Идеально для save/load и сети.
 */
data class Orbit(
    @JsonProperty("centerX") val centerX: Double = 0.0,
    @JsonProperty("centerY") val centerY: Double = 0.0,
    @JsonProperty("radius") val radius: Double,
    @JsonProperty("periodTicks") val periodTicks: Long,
    @JsonProperty("phase0") val phase0: Double = 0.0,
    @JsonProperty("clockwise") val clockwise: Boolean = false
) {
    init {
        require(radius > 0.0) { "orbit radius must be > 0" }
        require(periodTicks > 0) { "orbit periodTicks must be > 0" }
    }

    fun positionAt(tick: Long): Coordinates {
        val t = ((tick % periodTicks) + periodTicks) % periodTicks
        val dir = if (clockwise) -1.0 else 1.0
        val angle = phase0 + dir * 2.0 * PI * t.toDouble() / periodTicks.toDouble()
        return Coordinates(
            (centerX + radius * cos(angle)).toInt(),
            (centerY + radius * sin(angle)).toInt()
        )
    }

    fun offsetAt(tick: Long): Coordinates {
        val t = ((tick % periodTicks) + periodTicks) % periodTicks
        val dir = if (clockwise) -1.0 else 1.0
        val angle = phase0 + dir * 2.0 * PI * t.toDouble() / periodTicks.toDouble()
        return Coordinates(
            (radius * cos(angle)).toInt(),
            (radius * sin(angle)).toInt()
        )
    }

    /**
     * Единичное направление от центра орбиты к телу на тике [tick].
     *
     * Нужно барицентрическим парам: планета и её крупная луна качаются
     * вокруг общего центра масс в противоположные стороны, и обоим нужен
     * один и тот же угол без повторного расчёта радиуса.
     */
    fun directionAtFloat(tick: Long): Pair<Float, Float> {
        val t = ((tick % periodTicks) + periodTicks) % periodTicks
        val dir = if (clockwise) -1.0 else 1.0
        val angle = phase0 + dir * 2.0 * PI * t.toDouble() / periodTicks.toDouble()
        return Pair(cos(angle).toFloat(), sin(angle).toFloat())
    }

    /**
     * Float-версия positionAt. Без округления до Int.
     * Используется для рендера с интерполяцией.
     */
    fun positionAtFloat(tick: Long): Pair<Float, Float> {
        val t = ((tick % periodTicks) + periodTicks) % periodTicks
        val dir = if (clockwise) -1.0 else 1.0
        val angle = phase0 + dir * 2.0 * PI * t.toDouble() / periodTicks.toDouble()
        return Pair(
            (centerX + radius * cos(angle)).toFloat(),
            (centerY + radius * sin(angle)).toFloat()
        )
    }
}
