package org.oncraft.world.engine

import org.oncraft.galaxy.model.Galaxy
import org.oncraft.world.model.WorldTier

/**
 * Назначает тир система по расстоянию до игрока.
 *
 * - NEAR: система игрока.
 * - MID: соседние (1 прыжок).
 * - FAR: 2 прыжка.
 * - DORMANT: всё остальное.
 */
class WorldTierAssigner {

    fun assignTier(
        galaxy: Galaxy,
        currentSystemId: String,
        targetSystemId: String
    ): WorldTier {
        if (targetSystemId == currentSystemId) return WorldTier.NEAR

        val routes = galaxy.routes
        val neighbors = routes
            .filter { it.fromSystemId == currentSystemId || it.toSystemId == currentSystemId }
            .map { if (it.fromSystemId == currentSystemId) it.toSystemId else it.fromSystemId }
            .toSet()

        if (targetSystemId in neighbors) return WorldTier.MID

        val twoHop = neighbors.flatMap { neighbor ->
            routes
                .filter { it.fromSystemId == neighbor || it.toSystemId == neighbor }
                .map { if (it.fromSystemId == neighbor) it.toSystemId else it.fromSystemId }
        }.toSet()

        return if (targetSystemId in twoHop) WorldTier.FAR else WorldTier.DORMANT
    }
}
