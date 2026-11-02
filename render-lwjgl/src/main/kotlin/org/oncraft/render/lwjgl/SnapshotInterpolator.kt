package org.oncraft.render.lwjgl

import org.oncraft.render.api.RenderPoint
import org.oncraft.render.api.RenderSnapshot
import java.lang.Math.IEEEremainder

/** Render-thread-only two-snapshot buffer. No domain or OpenGL ownership. */
class SnapshotInterpolator(private val tickNanos: Long = 33_333_333L) {
    private var previous: RenderSnapshot? = null
    private var current: RenderSnapshot? = null
    private var receivedAt: Long = 0L

    fun offer(snapshot: RenderSnapshot, nowNanos: Long) {
        val old = current
        if (old != null && old.systemId == snapshot.systemId && snapshot.sequence <= old.sequence) return
        previous = if (old?.systemId == snapshot.systemId) old else null
        current = snapshot
        receivedAt = nowNanos
    }

    fun sample(nowNanos: Long): RenderSnapshot? {
        val to = current ?: return null
        val from = previous ?: return to
        val alpha = ((nowNanos - receivedAt).toDouble() / tickNanos).coerceIn(0.0, 1.0).toFloat()
        return interpolate(from, to, alpha)
    }

    private fun interpolate(from: RenderSnapshot, to: RenderSnapshot, alpha: Float): RenderSnapshot {
        val oldShips = from.ships.associateBy { it.id }
        val oldBodies = from.bodies.associateBy { it.id }
        return to.copy(
            ships = to.ships.map { ship ->
                val old = oldShips[ship.id] ?: return@map ship
                val heading = old.heading + IEEEremainder(ship.heading - old.heading, 360.0) * alpha
                ship.copy(
                    position = lerp(old.position, ship.position, alpha),
                    heading = (heading % 360.0 + 360.0) % 360.0,
                )
            },
            bodies = to.bodies.map { body ->
                val old = oldBodies[body.id] ?: return@map body
                body.copy(position = lerp(old.position, body.position, alpha))
            },
        )
    }

    private fun lerp(a: RenderPoint, b: RenderPoint, t: Float) = RenderPoint(
        a.x + (b.x - a.x) * t,
        a.y + (b.y - a.y) * t,
    )
}
