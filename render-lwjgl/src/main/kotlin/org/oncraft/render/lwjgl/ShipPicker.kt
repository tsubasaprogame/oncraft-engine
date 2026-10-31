package org.oncraft.render.lwjgl

import org.joml.Vector3f
import org.oncraft.render.api.RenderSnapshot

object ShipPicker {
    fun pick(
        snapshot: RenderSnapshot,
        camera: OrbitCamera,
        windowX: Double,
        windowY: Double,
        width: Int,
        height: Int,
        target: Vector3f,
        radiusPx: Float = 22f,
    ): String? {
        if (width <= 0 || height <= 0 || radiusPx < 0f) return null
        val radiusSquared = radiusPx.toDouble() * radiusPx
        var bestId: String? = null
        var bestDistance = Double.POSITIVE_INFINITY
        snapshot.ships.forEach { ship ->
            if (ship.player || ship.hullHp <= 0) return@forEach
            val screen = camera.worldToScreen(
                Vector3f(ship.position.x / WORLD_SCALE, SHIP_HEIGHT, -ship.position.y / WORLD_SCALE),
                width,
                height,
                target,
            ) ?: return@forEach
            val dx = screen.x - windowX
            val dy = screen.y - windowY
            val distance = dx * dx + dy * dy
            if (distance <= radiusSquared && (distance < bestDistance || (distance == bestDistance && ship.id < bestId!!))) {
                bestId = ship.id
                bestDistance = distance
            }
        }
        return bestId
    }

    private const val WORLD_SCALE = 10f
    private const val SHIP_HEIGHT = 0.65f
}
