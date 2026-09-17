package org.oncraft.entity.model

/**
 * Что-то, что может перемещаться по сетке.
 */
interface Movable : Entity {
    val coordinates: Coordinates
    val speed: Int
}
