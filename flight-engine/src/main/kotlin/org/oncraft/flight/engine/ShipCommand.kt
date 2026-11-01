package org.oncraft.flight.engine

/**
 * Команда управления кораблём на один тик.
 * thrust: 0.0 - 1.0 (доля от максимальной тяги)
 * turn: -1.0 - 1.0 (влево/вправо)
 */
data class ShipCommand(
    val thrust: Double = 0.0,
    val turn: Double = 0.0
) {
    init {
        require(thrust in 0.0..1.0) { "thrust must be in [0,1], got $thrust" }
        require(turn in -1.0..1.0) { "turn must be in [-1,1], got $turn" }
    }

    companion object {
        val IDLE = ShipCommand(0.0, 0.0)
        val FULL_THRUST = ShipCommand(1.0, 0.0)
    }
}
