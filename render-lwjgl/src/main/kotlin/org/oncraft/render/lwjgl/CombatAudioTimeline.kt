package org.oncraft.render.lwjgl

import org.oncraft.audio.AudioEngine
import org.oncraft.audio.AudioPosition
import org.oncraft.render.api.RenderLocationKind
import org.oncraft.render.api.RenderShot
import org.oncraft.render.api.RenderSnapshot

internal class CombatAudioTimeline(
    private val tickNanos: Long = 33_333_333L,
    private val playAt: (String, AudioPosition) -> Unit = AudioEngine::playAt,
) {
    private data class ShotKey(val systemId: String, val turn: Int, val volley: Int)
    private data class State(
        val shot: RenderShot,
        val elapsedAtReceipt: Int,
        val receivedAt: Long,
        val explosion: Boolean,
        var fired: Boolean = false,
        var impacted: Boolean = false,
    )

    private var current: RenderSnapshot? = null
    private var states = emptyMap<ShotKey, State>()
    private val explodedTargets = mutableSetOf<String>()

    fun offer(snapshot: RenderSnapshot, nowNanos: Long) {
        val old = current
        if (old != null && old.systemId == snapshot.systemId && snapshot.sequence <= old.sequence) return
        if (snapshot.location.kind != RenderLocationKind.SPACE) {
            current = null
            states = emptyMap()
            explodedTargets.clear()
            return
        }
        if (old?.systemId != snapshot.systemId) {
            states = emptyMap()
            explodedTargets.clear()
        }

        val previousHull = old
            ?.takeIf { it.systemId == snapshot.systemId }
            ?.ships
            ?.associate { it.id to it.hullHp }
            .orEmpty()
        val destroyed = snapshot.ships.filter { ship ->
            previousHull[ship.id]?.let { it > 0 } == true && ship.hullHp <= 0
        }.mapTo(mutableSetOf()) { it.id }
        val combat = snapshot.combat
        val elapsed = combat?.let { (it.resolutionTicksTotal - it.tickRemaining).coerceAtLeast(0) } ?: 0
        states = combat?.lastShots.orEmpty()
            .sortedWith(compareBy<RenderShot> { it.delayTicks }.thenBy { it.volleyIndex })
            .associate { shot ->
                val key = ShotKey(snapshot.systemId, combat!!.turnNumber, shot.volleyIndex)
                val previous = states[key]
                val isNew = previous == null
                val explosion = previous?.explosion == true ||
                    (isNew && shot.targetId in destroyed && explodedTargets.add(shot.targetId))
                val state = if (previous != null && previous.elapsedAtReceipt == elapsed) {
                    previous.copy(shot = shot, explosion = explosion)
                } else {
                    State(shot, elapsed, nowNanos, explosion, previous?.fired == true, previous?.impacted == true)
                }
                key to state
            }
        current = snapshot
    }

    fun sample(nowNanos: Long) {
        states.values.sortedWith(compareBy<State> { it.shot.delayTicks }.thenBy { it.shot.volleyIndex })
            .forEach { state ->
                val fraction = ((nowNanos - state.receivedAt).toDouble() / tickNanos).coerceAtLeast(0.0)
                val age = state.elapsedAtReceipt - state.shot.delayTicks + fraction
                if (!state.fired && age >= 0.0) {
                    playAt(LASER, SpatialAudioCoordinates.position(state.shot.from))
                    state.fired = true
                }
                if (!state.impacted && age >= IMPACT_TICKS) {
                    if (state.shot.damage > 0) {
                        playAt(HIT, SpatialAudioCoordinates.position(state.shot.to))
                    }
                    if (state.explosion) {
                        playAt(EXPLOSION, SpatialAudioCoordinates.position(state.shot.to))
                    }
                    state.impacted = true
                }
            }
    }

    private companion object {
        const val IMPACT_TICKS = 8.0
        const val LASER = "audio/combat/laser.wav"
        const val HIT = "audio/combat/hit.wav"
        const val EXPLOSION = "audio/combat/explosion.wav"
    }
}
