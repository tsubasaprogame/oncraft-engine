package org.oncraft.template

import org.oncraft.ecs.ComponentKey
import org.oncraft.ecs.save.EcsCodecRegistry
import org.oncraft.ecs.save.EcsSnapshotCodec
import org.oncraft.ecs.save.JacksonComponentCodec

/** Deterministic 2D position in metres. */
data class Position2D(
    val x: Double = 0.0,
    val y: Double = 0.0,
) {
    init {
        require(x.isFinite()) { "Position2D.x must be finite: $x" }
        require(y.isFinite()) { "Position2D.y must be finite: $y" }
    }
}

/** Deterministic 2D velocity in metres per second. */
data class Velocity2D(
    val vx: Double = 0.0,
    val vy: Double = 0.0,
) {
    init {
        require(vx.isFinite()) { "Velocity2D.vx must be finite: $vx" }
        require(vy.isFinite()) { "Velocity2D.vy must be finite: $vy" }
    }
}

/**
 * A collectible pickup.
 *
 * [serial] is the deterministic spawn sequence number and becomes the render id
 * `pickup-<serial>`. It is owned by simulation state, never by entity index, so a reused ECS slot
 * cannot leak an old identity into the scene.
 */
data class Pickup(
    val serial: Long = 1L,
    val value: Int = 1,
) {
    init {
        require(serial >= 1L) { "Pickup.serial must be positive: $serial" }
        require(value >= 1) { "Pickup.value must be positive: $value" }
    }
}

/** Marker component for the single player-controlled entity. */
data class Player(val playerId: String = PLAYER_ID) {
    init {
        require(playerId == PLAYER_ID) { "Template supports one player id '$PLAYER_ID', got '$playerId'" }
    }

    companion object {
        const val PLAYER_ID: String = "player"
    }
}

/** Current score, stored on the player entity. */
data class Score(val value: Int = 0) {
    init {
        require(value >= 0) { "Score.value must be non-negative: $value" }
    }
}

/**
 * Singleton simulation state. Every field that the next tick depends on is persisted with the ECS
 * snapshot, including the tick, the spawn cursor and the seed. There is no hidden mutable RNG state
 * outside the world.
 */
data class SimulationState(
    val tick: Long = 0L,
    val seed: Long = TemplateWorld.DEFAULT_SEED,
    val spawnSerial: Long = 1L,
    val nextSpawnTick: Long = TemplateSimulation.SPAWN_EVERY_TICKS,
    val spawned: Long = 0L,
    val collected: Long = 0L,
) {
    init {
        require(tick >= 0L) { "SimulationState.tick must be non-negative: $tick" }
        require(spawnSerial >= 1L) { "SimulationState.spawnSerial must be positive: $spawnSerial" }
        require(nextSpawnTick >= 0L) {
            "SimulationState.nextSpawnTick must be non-negative: $nextSpawnTick"
        }
        require(spawned >= 0L) { "SimulationState.spawned must be non-negative: $spawned" }
        require(collected >= 0L) { "SimulationState.collected must be non-negative: $collected" }
    }
}

/** Component keys and the codec registry for the template world. */
object TemplateWorld {
    const val DEFAULT_SEED: Long = 0x7E47_3A11_9C0D_5EEDL

    val positionKey: ComponentKey<Position2D> = ComponentKey.of()
    val velocityKey: ComponentKey<Velocity2D> = ComponentKey.of()
    val pickupKey: ComponentKey<Pickup> = ComponentKey.of()
    val playerKey: ComponentKey<Player> = ComponentKey.of()
    val scoreKey: ComponentKey<Score> = ComponentKey.of()
    val simulationKey: ComponentKey<SimulationState> = ComponentKey.of()

    /** Jackson codecs are sufficient: every component is an immutable validated data class. */
    fun registry(): EcsCodecRegistry = EcsCodecRegistry.of(
        JacksonComponentCodec.of(positionKey),
        JacksonComponentCodec.of(velocityKey),
        JacksonComponentCodec.of(pickupKey),
        JacksonComponentCodec.of(playerKey),
        JacksonComponentCodec.of(scoreKey),
        JacksonComponentCodec.of(simulationKey),
    )

    fun codec(): EcsSnapshotCodec = EcsSnapshotCodec(registry())
}
