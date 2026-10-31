package org.oncraft.render.lwjgl

import org.oncraft.render.api.RenderShot
import org.oncraft.render.api.RenderSnapshot

data class ActiveVolleyShot(
    val shot: RenderShot,
    val ageTicks: Float,
)

class VolleyTimeline(private val tickNanos: Long = 33_333_333L) {
    private var current: RenderSnapshot? = null
    private var receivedAt: Long = 0L

    fun offer(snapshot: RenderSnapshot, nowNanos: Long) {
        val old = current
        if (old != null && old.systemId == snapshot.systemId && snapshot.sequence <= old.sequence) return
        current = snapshot
        receivedAt = nowNanos
    }

    fun sample(nowNanos: Long): List<ActiveVolleyShot> {
        val combat = current?.combat ?: return emptyList()
        val elapsedTicks = (combat.resolutionTicksTotal - combat.tickRemaining).coerceAtLeast(0)
        val fraction = ((nowNanos - receivedAt).toDouble() / tickNanos).coerceIn(0.0, 1.0)
        return combat.lastShots
            .asSequence()
            .filter { it.delayTicks <= elapsedTicks }
            .sortedWith(compareBy<RenderShot> { it.delayTicks }.thenBy { it.volleyIndex })
            .map { shot ->
                ActiveVolleyShot(
                    shot = shot,
                    ageTicks = (elapsedTicks - shot.delayTicks + fraction).toFloat(),
                )
            }
            .toList()
    }
}
