package org.oncraft.app.system

import org.oncraft.blueprint.engine.BlueprintSpawner
import org.oncraft.blueprint.model.BlueprintRegistry
import org.oncraft.blueprint.model.EntityBlueprint
import org.oncraft.entity.model.Coordinates
import org.oncraft.grid.model.GridNavigator
import org.oncraft.grid.model.SystemMap
import org.oncraft.system.state.ControllerType
import org.oncraft.system.state.ShipInSpace
import org.oncraft.system.state.SystemState
import org.oncraft.system.state.Velocity
import kotlin.random.Random

class SystemSpawner(
    private val blueprints: BlueprintRegistry,
    private val spawner: BlueprintSpawner
) {

    fun populate(
        map: SystemMap,
        playerShipId: String,
        currentState: SystemState,
        seed: Long
    ): SystemState {
        val rng = Random(seed)
        val rules = rulesFor(map.systemId)
        val player = currentState.findShip(playerShipId)
            ?: return currentState

        val candidates = blueprints.all().filter { rules.allows(it) }
        if (candidates.isEmpty()) return currentState

        var state = currentState
        val occupied = mutableListOf(player.coordinates)
        var spawned = 0
        var attempts = 0
        while (spawned < rules.maxShips && attempts < 100) {
            attempts++
            val bp = candidates.random(rng)
            val pos = randomPosition(map, player.coordinates, occupied, rng)
                ?: continue
            val entity = spawner.spawn(bp, pos, rng)
            val ship = entity.ship ?: continue
            val shipInSpace = ShipInSpace(
                shipId = ship.id,
                ship = ship,
                coordinates = pos,
                velocity = Velocity.ZERO,
                heading = rng.nextDouble() * 360.0,
                controller = ControllerType.AI_PIRATE,
                faction = bp.faction ?: "neutral"
            )
            state = state.withShip(shipInSpace)
            occupied.add(pos)
            spawned++
        }
        return state
    }
}

private fun randomPosition(
    map: SystemMap,
    playerCoords: Coordinates,
    occupied: List<Coordinates>,
    rng: Random
): Coordinates? {
    repeat(50) {
        val x = rng.nextInt(map.width)
        val y = rng.nextInt(map.height)
        val pos = Coordinates(x, y)
        if (GridNavigator.distance(pos, playerCoords) < 200) return@repeat
        for (o in occupied) {
            if (GridNavigator.distance(pos, o) < 50) return@repeat
        }
        return pos
    }
    return null
}

private fun rulesFor(systemId: String): SpawnRules = when (systemId) {
    "sol", "alpha_centauri" -> SpawnRules(setOf("patrol", "trader"), maxShips = 3)
    "sirius", "tau_ceti"    -> SpawnRules(setOf("trader", "aggressive"), maxShips = 4)
    "ironhold"              -> SpawnRules(setOf("aggressive", "trader"), maxShips = 5)
    "blackwater"            -> SpawnRules(setOf("aggressive"), maxShips = 6)
    else                    -> SpawnRules(setOf("patrol", "trader"), maxShips = 3)
}

data class SpawnRules(
    val allowedBehaviors: Set<String>,
    val maxShips: Int,
    val minDistanceFromPlayer: Int = 200,
    val minDistanceBetween: Int = 50
) {
    fun allows(bp: EntityBlueprint): Boolean =
        bp.behavior != null && bp.behavior in allowedBehaviors
}
