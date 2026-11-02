package org.oncraft.render.bridge

import org.oncraft.entity.model.Coordinates
import org.oncraft.session.api.FlightSession
import org.oncraft.system.state.ShipInSpace
import org.oncraft.system.state.Velocity

/** Places the nearest live NPC nearby for an opt-in manual combat run. */
internal fun prepareCombatStand(
    session: FlightSession,
    enabled: Boolean,
    materializeNpc: () -> ShipInSpace? = { null },
) {
    if (!enabled) return
    val player = session.playerShip() ?: error("Combat stand requires a player ship")
    val target = session.state.ships.values
        .filter { it.shipId != player.shipId && it.isAlive }
        .minByOrNull { ship ->
            val dx = (ship.coordinates.x - player.coordinates.x).toDouble()
            val dy = (ship.coordinates.y - player.coordinates.y).toDouble()
            dx * dx + dy * dy
        }
        ?: materializeNpc()?.also { ship ->
            session.replaceState(session.state.withShip(ship))
        }
        ?: error("Combat stand requires a living NPC")
    session.replaceState(
        session.state.updateShip(target.shipId) { ship ->
            ship.copy(
                coordinates = Coordinates(player.coordinates.x + COMBAT_STAND_DISTANCE, player.coordinates.y),
                velocity = Velocity.ZERO,
                targetCoordinates = null,
                targetObjectId = null,
            )
        },
    )
}

private const val COMBAT_STAND_DISTANCE = 100
