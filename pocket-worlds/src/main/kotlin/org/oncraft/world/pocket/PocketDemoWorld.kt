package org.oncraft.world.pocket

import org.oncraft.ecs.ComponentKey
import org.oncraft.ecs.EcsWorld
import org.oncraft.ecs.save.EcsCodecRegistry
import org.oncraft.ecs.save.EcsSnapshotCodec
import org.oncraft.ecs.save.JacksonComponentCodec

/** Deterministic demo component: a 2D integer position. */
data class PocketDemoPosition(val x: Int, val y: Int)

/** Deterministic demo component: current and maximum health. */
data class PocketDemoHealth(val current: Int, val max: Int)

/** Deterministic demo component: a stable role label. */
data class PocketDemoTag(val value: String)

/**
 * Small deterministic ECS world used by the pocket-world CLI and smoke tests.
 *
 * The world intentionally contains a destroyed-and-reused slot (generation 1), a free slot, empty
 * entities and several component kinds. It exercises the exact restore path rather than a
 * convenient re-creation of the same values.
 */
object PocketDemoWorld {

    val positionKey: ComponentKey<PocketDemoPosition> = ComponentKey.of()
    val healthKey: ComponentKey<PocketDemoHealth> = ComponentKey.of()
    val tagKey: ComponentKey<PocketDemoTag> = ComponentKey.of()

    /** Registry for the demo components. */
    fun registry(): EcsCodecRegistry = EcsCodecRegistry.of(
        JacksonComponentCodec.of(positionKey),
        JacksonComponentCodec.of(healthKey),
        JacksonComponentCodec.of(tagKey),
    )

    /** Snapshot codec for the demo components. */
    fun codec(): EcsSnapshotCodec = EcsSnapshotCodec(registry())

    /**
     * Builds the initial world.
     *
     * Layout: `0` scout, `1` builder (reused generation 1), `2` drone, `3` empty entity, `4` empty
     * entity reused at generation 1, `5` free slot at generation 1.
     */
    fun create(): EcsWorld {
        val world = EcsWorld()
        val scout = world.create()
        val temporary = world.create()
        val drone = world.create()

        world.add(scout, positionKey, PocketDemoPosition(0, 0))
        world.add(scout, healthKey, PocketDemoHealth(current = 10, max = 10))
        world.add(scout, tagKey, PocketDemoTag("scout"))

        world.add(temporary, positionKey, PocketDemoPosition(1, 0))
        world.add(temporary, healthKey, PocketDemoHealth(current = 6, max = 10))
        world.add(temporary, tagKey, PocketDemoTag("temporary"))

        world.add(drone, positionKey, PocketDemoPosition(2, 0))
        world.add(drone, healthKey, PocketDemoHealth(current = 4, max = 6))

        check(world.destroy(temporary))

        val builder = world.create() // index 1, generation 1
        world.add(builder, positionKey, PocketDemoPosition(3, 1))
        world.add(builder, healthKey, PocketDemoHealth(current = 9, max = 10))
        world.add(builder, tagKey, PocketDemoTag("builder"))

        world.create() // index 3, intentionally empty
        val reusable = world.create() // index 4
        check(world.destroy(reusable)) // index 4, generation 1, free
        world.create() // index 4, generation 1, alive and empty

        val free = world.create() // index 5
        check(world.destroy(free)) // index 5, generation 1, free
        return world
    }

    /**
     * Applies one deterministic tick of movement and occasional damage.
     *
     * No wall clock, RNG or hash iteration participates: every delta is derived from [tick] and the
     * current component values only.
     */
    fun advance(world: EcsWorld, tick: Long) {
        require(tick >= 0) { "tick must be non-negative: $tick" }
        val entities = world.entities()
        for (entity in entities) {
            val position = world.get(entity, positionKey) ?: continue
            world.add(
                entity,
                positionKey,
                PocketDemoPosition(
                    x = position.x + 1,
                    y = position.y + ((tick % 3).toInt()),
                ),
            )
            if (tick > 0 && tick % 2 == 0L) {
                val health = world.get(entity, healthKey) ?: continue
                world.add(
                    entity,
                    healthKey,
                    health.copy(current = maxOf(1, health.current - 1)),
                )
            }
        }
    }

    /** Snapshot ticks for a run of [ticks] steps: start, midpoint when distinct, and end. */
    fun snapshotTicks(ticks: Int): List<Long> {
        require(ticks >= 0) { "ticks must be non-negative: $ticks" }
        return listOf(0L, ticks / 2L, ticks.toLong()).distinct().sorted()
    }
}
