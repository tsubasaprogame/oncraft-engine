package org.oncraft.world.engine

import org.oncraft.world.model.InstanceLocation
import org.oncraft.world.model.InstanceState
import org.oncraft.world.model.PersistentInstance
import kotlin.random.Random

/**
 * Создаёт PersistentInstance. Детерминированный.
 */
class InstanceFactory {

    fun spawn(
        blueprintId: String,
        location: InstanceLocation,
        factionId: String? = null,
        tick: Long = 0L,
        rng: Random
    ): PersistentInstance {
        val instanceId = generateId(blueprintId, rng)
        return PersistentInstance(
            instanceId = instanceId,
            blueprintId = blueprintId,
            overrides = null,
            location = location,
            state = InstanceState.ALIVE,
            createdAt = tick,
            lastSimulatedTick = tick,
            factionId = factionId
        )
    }

    private fun generateId(blueprintId: String, rng: Random): String {
        val suffix = rng.nextLong().toString(16).take(8).padStart(8, '0')
        return "$blueprintId-$suffix"
    }
}
