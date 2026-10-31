package org.oncraft.render.lwjgl

import org.oncraft.render.api.RenderBodyKind
import org.oncraft.render.api.RenderSnapshot

object LandingTargetSelector {
    fun nearestPlanetOrMoon(snapshot: RenderSnapshot): String? {
        val player = snapshot.ships.firstOrNull { it.player } ?: return null
        var nearestId: String? = null
        var nearestDistance = Double.POSITIVE_INFINITY
        snapshot.bodies.forEach { body ->
            if (body.kind != RenderBodyKind.PLANET && body.kind != RenderBodyKind.MOON) return@forEach
            val dx = (body.position.x - player.position.x).toDouble()
            val dy = (body.position.y - player.position.y).toDouble()
            val distance = dx * dx + dy * dy
            if (distance < nearestDistance || (distance == nearestDistance && body.id < nearestId!!)) {
                nearestId = body.id
                nearestDistance = distance
            }
        }
        return nearestId
    }
}
