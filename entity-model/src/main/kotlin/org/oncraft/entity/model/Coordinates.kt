package org.oncraft.entity.model

/**
 * Простая 2D-координата. Не тянет :grid-model — это базовая утилита.
 */
data class Coordinates(
    val x: Int,
    val y: Int
) {
    fun move(dx: Int, dy: Int): Coordinates = Coordinates(x + dx, y + dy)

    fun distanceTo(other: Coordinates): Double {
        val dx = (x - other.x).toDouble()
        val dy = (y - other.y).toDouble()
        return kotlin.math.sqrt(dx * dx + dy * dy)
    }
}
