package org.oncraft.render.lwjgl

import org.oncraft.render.api.RenderShot
import org.oncraft.render.api.RenderSnapshot

data class ActiveVolleyShot(
    val shot: RenderShot,
    val ageTicks: Float,
)

private data class VolleyShotKey(
    val systemId: String,
    val turnNumber: Int,
    val volleyIndex: Int,
)

private data class VolleyShotState(
    val shot: RenderShot,
    val elapsedTicks: Int,
    val receivedAt: Long,
)

class VolleyTimeline(private val tickNanos: Long = 33_333_333L) {
    private var current: RenderSnapshot? = null
    private var shotStates: Map<VolleyShotKey, VolleyShotState> = emptyMap()

    fun offer(snapshot: RenderSnapshot, nowNanos: Long) {
        val old = current
        if (old != null && old.systemId == snapshot.systemId && snapshot.sequence <= old.sequence) return
        current = snapshot
        val combat = snapshot.combat
        if (combat == null) {
            shotStates = emptyMap()
            return
        }
        val elapsedTicks = (combat.resolutionTicksTotal - combat.tickRemaining).coerceAtLeast(0)
        shotStates = combat.lastShots.associate { shot ->
            val key = VolleyShotKey(snapshot.systemId, combat.turnNumber, shot.volleyIndex)
            val previous = shotStates[key]
            val state = if (previous != null && previous.elapsedTicks == elapsedTicks) {
                previous.copy(shot = shot)
            } else {
                VolleyShotState(shot, elapsedTicks, nowNanos)
            }
            key to state
        }
    }

    fun sample(nowNanos: Long): List<ActiveVolleyShot> {
        val combat = current?.combat ?: return emptyList()
        val elapsedTicks = (combat.resolutionTicksTotal - combat.tickRemaining).coerceAtLeast(0)
        return shotStates.values
            .asSequence()
            .filter { it.shot.delayTicks <= elapsedTicks }
            .sortedWith(compareBy<VolleyShotState> { it.shot.delayTicks }.thenBy { it.shot.volleyIndex })
            .map { state ->
                val fraction = ((nowNanos - state.receivedAt).toDouble() / tickNanos).coerceIn(0.0, 1.0)
                ActiveVolleyShot(
                    shot = state.shot,
                    ageTicks = (state.elapsedTicks - state.shot.delayTicks + fraction).toFloat(),
                )
            }
            .toList()
    }
}
