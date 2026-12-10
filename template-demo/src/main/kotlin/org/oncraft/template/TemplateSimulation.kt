package org.oncraft.template

import org.oncraft.ecs.EcsWorld
import org.oncraft.ecs.EntityId
import org.oncraft.procgen.SeededRandom
import org.oncraft.render.api.RenderSnapshot
import java.lang.Double.doubleToRawLongBits
import kotlin.math.cos
import kotlin.math.sin

/**
 * Deterministic, caller-driven pickup game used by the template.
 *
 * One [stepTick] advances exactly one 60 Hz simulation tick. The simulation never reads a wall
 * clock, never uses a thread-local/global RNG and never starts a thread. Rendering and persistence
 * are edges: [TemplateScene] maps the world to a schema-v1 [RenderSnapshot] and
 * [TemplateStore] saves/restores the same [EcsWorld] through `:pocket-worlds`.
 *
 * The player follows a fixed ring path (auto-steering, no input). Pickups are placed on the same
 * ring at seeded lanes, so the player collects them as it laps. A collected pickup is destroyed
 * and a new one is spawned immediately; its serial and the persisted spawn cursor make that
 * respawn reproducible after a save/load.
 */
class TemplateSimulation private constructor(
    val world: EcsWorld,
    private val worldEntity: EntityId,
    private val playerEntity: EntityId,
    private val seed: Long,
) {

    private var sequence = 0L

    /** Number of completed ticks. Always equals [SimulationState.tick]. */
    val tickCount: Long
        get() = state().tick

    /** Snapshot of the current state before the first published tick. Sequence zero is never published. */
    fun initialSnapshot(): RenderSnapshot =
        TemplateScene.snapshot(nextSequence(), tickCount, world)

    /**
     * Spawns due pickups, moves the player, resolves contacts, advances the tick and publishes a
     * snapshot every [PUBLISH_EVERY_TICKS] ticks (30 Hz at 60 Hz simulation).
     */
    fun stepTick(): RenderSnapshot? {
        val start = state()
        spawnScheduled(start.tick)
        movePlayer(start.tick)
        collectPickups()

        val current = state()
        writeState(current.copy(tick = current.tick + 1L))
        val tick = current.tick + 1L
        if (tick % PUBLISH_EVERY_TICKS != 0L) {
            return null
        }
        return TemplateScene.snapshot(nextSequence(), tick, world)
    }

    /** Stable diagnostics for logs, CLI smoke output and tests. */
    fun diagnostics(): TemplateDiagnostics {
        val state = state()
        val score = world.require(playerEntity, TemplateWorld.scoreKey)
        val position = world.require(playerEntity, TemplateWorld.positionKey)
        return TemplateDiagnostics(
            tick = state.tick,
            seed = state.seed,
            score = score.value,
            pickups = pickupCount(),
            spawned = state.spawned,
            collected = state.collected,
            playerX = position.x,
            playerY = position.y,
            checksum = stateChecksum(),
        )
    }

    /** Pickups ordered by stable serial, not by entity slot. */
    fun pickups(): List<TemplatePickupView> =
        world.query(setOf(TemplateWorld.pickupKey))
            .mapNotNull { entity ->
                val pickup = world.get(entity, TemplateWorld.pickupKey) ?: return@mapNotNull null
                val position = world.get(entity, TemplateWorld.positionKey) ?: return@mapNotNull null
                TemplatePickupView(
                    serial = pickup.serial,
                    value = pickup.value,
                    x = position.x,
                    y = position.y,
                )
            }
            .sortedBy { it.serial }

    /**
     * Stable FNV-style checksum over gameplay state only. Entity indices, generations, render
     * sequences and wall-clock time are deliberately excluded: a save/load must not change it.
     */
    fun stateChecksum(): Long {
        var hash = CHECKSUM_SEED
        fun mix(value: Long) {
            hash = SeededRandom.mix64(hash xor value)
        }

        val state = state()
        val score = world.require(playerEntity, TemplateWorld.scoreKey)
        val position = world.require(playerEntity, TemplateWorld.positionKey)
        val velocity = world.require(playerEntity, TemplateWorld.velocityKey)

        mix(state.tick)
        mix(state.seed)
        mix(state.spawnSerial)
        mix(state.nextSpawnTick)
        mix(state.spawned)
        mix(state.collected)
        mix(score.value.toLong())
        mix(doubleToRawLongBits(position.x))
        mix(doubleToRawLongBits(position.y))
        mix(doubleToRawLongBits(velocity.vx))
        mix(doubleToRawLongBits(velocity.vy))
        for (pickup in pickups()) {
            mix(pickup.serial)
            mix(pickup.value.toLong())
            mix(doubleToRawLongBits(pickup.x))
            mix(doubleToRawLongBits(pickup.y))
        }
        return hash
    }

    private fun spawnScheduled(tick: Long) {
        var state = state()
        while (state.nextSpawnTick <= tick) {
            if (pickupCount() < MAX_PICKUPS) {
                spawnPickup(seed, state.spawnSerial)
                state = state.copy(
                    spawnSerial = state.spawnSerial + 1L,
                    spawned = state.spawned + 1L,
                )
            }
            state = state.copy(nextSpawnTick = state.nextSpawnTick + SPAWN_EVERY_TICKS)
        }
        writeState(state)
    }

    private fun movePlayer(tick: Long) {
        val angle = (tick.toDouble() / TICKS_PER_SECOND.toDouble()) * PLAYER_ANGULAR_SPEED
        val x = cos(angle) * PLAYER_RADIUS
        val y = sin(angle) * PLAYER_RADIUS
        val vx = -sin(angle) * PLAYER_SPEED
        val vy = cos(angle) * PLAYER_SPEED
        world.add(playerEntity, TemplateWorld.positionKey, Position2D(x, y))
        world.add(playerEntity, TemplateWorld.velocityKey, Velocity2D(vx, vy))
    }

    private fun collectPickups() {
        val playerPosition = world.require(playerEntity, TemplateWorld.positionKey)
        val candidates = world.query(setOf(TemplateWorld.pickupKey))
            .mapNotNull { entity ->
                world.get(entity, TemplateWorld.pickupKey)?.let { pickup -> entity to pickup }
            }
            .sortedBy { (_, pickup) -> pickup.serial }

        for ((entity, pickup) in candidates) {
            if (!world.isAlive(entity)) continue
            val position = world.get(entity, TemplateWorld.positionKey) ?: continue
            val dx = position.x - playerPosition.x
            val dy = position.y - playerPosition.y
            if (dx * dx + dy * dy > COLLECT_RADIUS * COLLECT_RADIUS) continue

            world.destroy(entity)
            val score = world.require(playerEntity, TemplateWorld.scoreKey)
            world.add(playerEntity, TemplateWorld.scoreKey, Score(score.value + pickup.value))

            val state = state()
            spawnPickup(seed, state.spawnSerial)
            writeState(
                state.copy(
                    spawnSerial = state.spawnSerial + 1L,
                    spawned = state.spawned + 1L,
                    collected = state.collected + 1L,
                ),
            )
        }
    }

    private fun spawnPickup(seed: Long, serial: Long): EntityId {
        val spawn = seededSpawn(seed, serial)
        val entity = world.create()
        world.add(entity, TemplateWorld.positionKey, spawn.position)
        world.add(entity, TemplateWorld.velocityKey, Velocity2D())
        world.add(entity, TemplateWorld.pickupKey, Pickup(serial = serial, value = spawn.value))
        return entity
    }

    private fun pickupCount(): Int = world.componentCount(TemplateWorld.pickupKey)

    private fun state(): SimulationState = world.require(worldEntity, TemplateWorld.simulationKey)

    private fun writeState(state: SimulationState) {
        world.add(worldEntity, TemplateWorld.simulationKey, state)
    }

    private fun nextSequence(): Long {
        sequence += 1L
        return sequence
    }

    companion object {
        const val TICKS_PER_SECOND: Long = 60L
        const val PUBLISH_EVERY_TICKS: Long = 2L
        const val SPAWN_EVERY_TICKS: Long = 45L
        const val INITIAL_PICKUPS: Int = 3
        const val MAX_PICKUPS: Int = 16
        const val PICKUP_LANE_COUNT: Int = 48
        const val MAX_PICKUP_VALUE: Int = 3

        const val PLAYER_RADIUS: Double = 8.0
        const val PLAYER_ANGULAR_SPEED: Double = 0.85
        val PLAYER_SPEED: Double = PLAYER_RADIUS * PLAYER_ANGULAR_SPEED

        const val PICKUP_RING_RADIUS: Double = PLAYER_RADIUS
        const val PICKUP_RING_JITTER: Double = 0.5
        const val COLLECT_RADIUS: Double = 1.0

        private const val PICKUP_LANE_JITTER: Double = 0.42
        private const val TWO_PI: Double = 2.0 * Math.PI

        private val CHECKSUM_SEED: Long =
            SeededRandom.seedOf("org.oncraft.template.simulation.v1")

        /** Fresh world: one player, one simulation entity and the initial seeded pickups. */
        fun new(seed: Long = TemplateWorld.DEFAULT_SEED): TemplateSimulation {
            val world = EcsWorld()
            val worldEntity = world.create()
            val playerEntity = world.create()

            world.add(playerEntity, TemplateWorld.playerKey, Player())
            world.add(
                playerEntity,
                TemplateWorld.positionKey,
                Position2D(PLAYER_RADIUS, 0.0),
            )
            world.add(
                playerEntity,
                TemplateWorld.velocityKey,
                Velocity2D(0.0, PLAYER_SPEED),
            )
            world.add(playerEntity, TemplateWorld.scoreKey, Score(0))

            var state = SimulationState(
                tick = 0L,
                seed = seed,
                spawnSerial = 1L,
                nextSpawnTick = SPAWN_EVERY_TICKS,
                spawned = 0L,
                collected = 0L,
            )
            world.add(worldEntity, TemplateWorld.simulationKey, state)

            repeat(INITIAL_PICKUPS) {
                val serial = state.spawnSerial
                val spawn = seededSpawn(seed, serial)
                val pickupEntity = world.create()
                world.add(pickupEntity, TemplateWorld.positionKey, spawn.position)
                world.add(pickupEntity, TemplateWorld.velocityKey, Velocity2D())
                world.add(
                    pickupEntity,
                    TemplateWorld.pickupKey,
                    Pickup(serial = serial, value = spawn.value),
                )
                state = state.copy(
                    spawnSerial = serial + 1L,
                    spawned = state.spawned + 1L,
                )
            }
            world.add(worldEntity, TemplateWorld.simulationKey, state)

            return TemplateSimulation(world, worldEntity, playerEntity, seed)
        }

        /**
         * Restores a simulation from a saved [EcsWorld]. The caller owns the world; the template
         * requires exactly one simulation and one player entity.
         */
        fun restore(world: EcsWorld): TemplateSimulation {
            val worldEntities = world.query(setOf(TemplateWorld.simulationKey))
            require(worldEntities.size == 1) {
                "Template world must contain exactly one SimulationState entity, " +
                    "found ${worldEntities.size}"
            }
            val playerEntities = world.query(setOf(TemplateWorld.playerKey))
            require(playerEntities.size == 1) {
                "Template world must contain exactly one Player entity, " +
                    "found ${playerEntities.size}"
            }
            val worldEntity = worldEntities.single()
            val playerEntity = playerEntities.single()
            val state = world.require(worldEntity, TemplateWorld.simulationKey)
            world.require(playerEntity, TemplateWorld.positionKey)
            world.require(playerEntity, TemplateWorld.velocityKey)
            world.require(playerEntity, TemplateWorld.scoreKey)
            return TemplateSimulation(world, worldEntity, playerEntity, state.seed)
        }

        private fun seededSpawn(seed: Long, serial: Long): SeededSpawn {
            val rng = SeededRandom(seed).fork(serial)
            val lane = rng.nextInt(PICKUP_LANE_COUNT)
            val laneAngle = TWO_PI * lane.toDouble() / PICKUP_LANE_COUNT.toDouble()
            val angleJitter = (rng.nextDouble() - 0.5) * PICKUP_LANE_JITTER *
                (TWO_PI / PICKUP_LANE_COUNT.toDouble())
            val radius = PICKUP_RING_RADIUS +
                (rng.nextDouble() - 0.5) * PICKUP_RING_JITTER
            val angle = laneAngle + angleJitter
            val value = 1 + rng.nextInt(MAX_PICKUP_VALUE)
            return SeededSpawn(
                position = Position2D(cos(angle) * radius, sin(angle) * radius),
                value = value,
            )
        }
    }
}

/** Stable diagnostics printed by the CLI and asserted by tests. */
data class TemplateDiagnostics(
    val tick: Long,
    val seed: Long,
    val score: Int,
    val pickups: Int,
    val spawned: Long,
    val collected: Long,
    val playerX: Double,
    val playerY: Double,
    val checksum: Long,
)

/** Read-only pickup row ordered by serial. */
data class TemplatePickupView(
    val serial: Long,
    val value: Int,
    val x: Double,
    val y: Double,
)

private data class SeededSpawn(
    val position: Position2D,
    val value: Int,
)
