package org.oncraft.render.bridge

import org.oncraft.app.system.SystemSession
import org.oncraft.entity.model.Coordinates
import org.oncraft.system.state.ShipInSpace
import org.oncraft.system.state.Velocity

private const val COMBAT_STAND_DISTANCE = 100

internal fun prepareCombatStand(session: SystemSession, enabled: Boolean) {
    if (!enabled) return
    val player = requireNotNull(session.playerShip()) { "Combat stand requires a player" }
    val target = session.state.ships.values
        .filter { it.shipId != player.shipId && it.isAlive }
        .minWithOrNull(
            compareBy<ShipInSpace> { distanceSquared(player.coordinates, it.coordinates) }
                .thenBy { it.shipId },
        )
        ?: error("Combat stand requires a living npc")
    val position = Coordinates(
        x = player.coordinates.x + COMBAT_STAND_DISTANCE,
        y = player.coordinates.y,
    )
    session.replaceState(
        session.state.withShip(
            target.copy(
                coordinates = position,
                velocity = Velocity.ZERO,
                fractionalAccum = Velocity.ZERO,
                targetCoordinates = null,
                targetShipId = null,
                targetObjectId = null,
                targetFloatX = null,
                targetFloatY = null,
            ),
        ),
    )
}

private fun distanceSquared(first: Coordinates, second: Coordinates): Long {
    val dx = first.x.toLong() - second.x.toLong()
    val dy = first.y.toLong() - second.y.toLong()
    return dx * dx + dy * dy
}
