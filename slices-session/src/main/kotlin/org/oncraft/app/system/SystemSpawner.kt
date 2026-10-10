package org.oncraft.app.system

import org.oncraft.blueprint.engine.BlueprintSpawner
import org.oncraft.blueprint.model.BlueprintRegistry
import org.oncraft.blueprint.model.EntityBlueprint
import org.oncraft.entity.model.Coordinates
import org.oncraft.space.model.GridNavigator
import org.oncraft.space.model.StarSystem
import org.oncraft.system.state.ControllerType
import org.oncraft.system.state.ShipInSpace
import org.oncraft.system.state.SystemState
import org.oncraft.system.state.Velocity
import org.oncraft.world.engine.InstanceRegistry
import org.oncraft.world.model.InstanceLocation
import org.oncraft.world.model.InstanceState
import org.oncraft.world.model.NpcRole
import org.oncraft.world.model.PersistentInstance
import org.oncraft.world.model.toControllerType
import kotlin.random.Random

class SystemSpawner(
    private val blueprints: BlueprintRegistry,
    private val spawner: BlueprintSpawner,
    private val instances: InstanceRegistry
) {

    fun populate(
        map: StarSystem,
        playerShipId: String,
        currentState: SystemState,
        seed: Long
    ): SystemState {
        val rng = Random(seed)
        val rules = rulesFor(map.id)
        val player = currentState.findShip(playerShipId)
            ?: return currentState

        // 1. Прилетевшие NPC (InTransit → toSystemId == map.id) — конвертируем в InSystem.
        val arrived = instances.all().filter { inst ->
            inst.isAlive &&
            inst.location is InstanceLocation.InTransit &&
            (inst.location as InstanceLocation.InTransit).toSystemId == map.id
        }
        arrived.forEach { inst ->
            val jp = map.jumpPoints.randomOrNull()
            val arrivalPos = jp?.coordinates ?: Coordinates(
                map.width / 2, map.height / 2
            )
            instances.update(inst.copy(
                location = InstanceLocation.InSystem(map.id, arrivalPos),
                state = InstanceState.ALIVE
            ))
            System.err.println("[System] ${inst.instanceId} arrived from transit")
        }

        // 2. Проверить реестр — есть ли уже instances в этой системе
        val existing = instances.all().filter { inst ->
            inst.isAlive &&
            inst.location is InstanceLocation.InSystem &&
            (inst.location as InstanceLocation.InSystem).systemId == map.id
        }

        if (existing.isNotEmpty()) {
            // 2a. Восстановить из реестра
            var state = currentState
            existing.forEach { inst ->
                val restored = restoreInstance(inst, rng) ?: return@forEach
                state = state.withShip(restored)
            }
            return state
        }

        // 2b. Свежий спавн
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

            val suffix = rng.nextLong().toString(16).take(8).padStart(8, '0')
            val instanceId = "${bp.id}-$suffix"
            val shipWithId = ship.copy(id = instanceId)

            val persistent = PersistentInstance(
                instanceId = instanceId,
                blueprintId = bp.id,
                overrides = null,
                location = InstanceLocation.InSystem(map.id, pos),
                state = InstanceState.ALIVE,
                createdAt = currentState.tick,
                lastSimulatedTick = currentState.tick,
                factionId = bp.faction
            )
            instances.add(persistent)

            // TD-78 Step 2: resolve ControllerType from blueprint.behavior
            val role = NpcRole.fromBehavior(bp.behavior) { unknownBehavior ->
                println("WARN: Unknown behavior '$unknownBehavior' for blueprint ${bp.id}, defaulting to CIVILIAN")
            }
            val controller = role.toControllerType()

            val shipInSpace = ShipInSpace(
                shipId = instanceId,
                ship = shipWithId,
                coordinates = pos,
                velocity = Velocity.ZERO,
                heading = rng.nextDouble() * 360.0,
                controller = controller,
                faction = bp.faction ?: "neutral",
                blueprintId = bp.id
            )
            state = state.withShip(shipInSpace)
            occupied.add(pos)
            spawned++
        }
        return state
    }

    private fun restoreInstance(
        inst: PersistentInstance,
        rng: Random
    ): ShipInSpace? {
        val loc = inst.location as? InstanceLocation.InSystem ?: return null
        val bp = blueprints.all().find { it.id == inst.blueprintId } ?: return null
        val entity = spawner.spawn(bp, loc.coordinates, rng)
        val ship = entity.ship ?: return null
        val shipWithId = ship.copy(id = inst.instanceId)
        // TD-78 Step 2: resolve ControllerType from blueprint.behavior
        val role = NpcRole.fromBehavior(bp.behavior) { unknownBehavior ->
            println("WARN: Unknown behavior '$unknownBehavior' for blueprint ${bp.id}, defaulting to CIVILIAN")
        }
        val controller = role.toControllerType()

        return ShipInSpace(
            shipId = inst.instanceId,
            ship = shipWithId,
            coordinates = loc.coordinates,
            velocity = Velocity.ZERO,
            heading = 0.0,
            controller = controller,
            faction = bp.faction ?: "neutral",
            blueprintId = bp.id
        )
    }
}

private fun randomPosition(
    map: StarSystem,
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
