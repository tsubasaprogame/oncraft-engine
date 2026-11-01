package org.oncraft.render.lwjgl

import org.oncraft.render.api.RenderLocationKind
import org.oncraft.render.api.RenderPoint
import org.oncraft.render.api.RenderSnapshot

data class ActiveDestruction(
    val shipId: String,
    val position: RenderPoint,
    val progress: Float,
)

class CombatDestructionTimeline {
    private data class Event(val shipId: String, val position: RenderPoint, val startedAt: Long)

    private var current: RenderSnapshot? = null
    private var events = emptyMap<String, Event>()

    fun offer(snapshot: RenderSnapshot, nowNanos: Long) {
        val old = current
        if (old != null && old.systemId == snapshot.systemId && snapshot.sequence <= old.sequence) return
        if (snapshot.location.kind != RenderLocationKind.SPACE) {
            current = null
            events = emptyMap()
            return
        }
        if (old?.systemId != snapshot.systemId) events = emptyMap()
        if (old?.systemId == snapshot.systemId) {
            val previousHull = old.ships.associate { it.id to it.hullHp }
            snapshot.ships.forEach { ship ->
                if (previousHull[ship.id]?.let { it > 0 } == true && ship.hullHp <= 0 && ship.id !in events) {
                    events += ship.id to Event(ship.id, ship.position, nowNanos)
                }
            }
        }
        current = snapshot
    }

    fun sample(nowNanos: Long): List<ActiveDestruction> = events.values.mapNotNull { event ->
        val elapsed = nowNanos - event.startedAt
        val progress = (elapsed.toFloat() / DURATION_NANOS).coerceIn(0f, 1f)
        if (elapsed > DURATION_NANOS) {
            null
        } else {
            ActiveDestruction(event.shipId, event.position, progress)
        }
    }.sortedBy { it.shipId }

    private companion object {
        const val DURATION_NANOS = 600_000_000L
    }
}
