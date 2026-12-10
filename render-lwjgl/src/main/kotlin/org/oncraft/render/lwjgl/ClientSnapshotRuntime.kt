package org.oncraft.render.lwjgl

import org.oncraft.render.api.RenderSnapshot
import java.util.concurrent.atomic.AtomicReference

internal data class ClientSnapshotFrame(
    val snapshot: RenderSnapshot?,
    val activeShots: List<ActiveVolleyShot>,
    val destructions: List<ActiveDestruction>,
)

/** Reader-thread ingress; render-thread-only consumers and sampling. */
internal class ClientSnapshotRuntime(
    private val interpolator: SnapshotInterpolator = SnapshotInterpolator(),
    private val volleyTimeline: VolleyTimeline = VolleyTimeline(),
    private val spatialAudioListener: SpatialAudioListener = SpatialAudioListener(),
    private val engineAudioScene: EngineAudioScene = EngineAudioScene(),
    private val moduleBreakAudioScene: ModuleBreakAudioScene = ModuleBreakAudioScene(),
    private val combatAudioTimeline: CombatAudioTimeline = CombatAudioTimeline(),
    private val destructionTimeline: CombatDestructionTimeline = CombatDestructionTimeline(),
) {
    private val latest = AtomicReference<RenderSnapshot?>()
    private var newest: RenderSnapshot? = null

    @Synchronized
    fun accept(snapshot: RenderSnapshot): Boolean {
        val old = newest
        if (old != null && old.systemId == snapshot.systemId && snapshot.sequence <= old.sequence) return false
        newest = snapshot
        latest.set(snapshot)
        return true
    }

    /** Latest accepted snapshot without consuming it; used by the CLI probe. */
    @Synchronized
    fun current(): RenderSnapshot? = newest

    fun advance(nowNanos: Long): ClientSnapshotFrame {
        latest.getAndSet(null)?.let { snapshot ->
            spatialAudioListener.update(snapshot)
            engineAudioScene.update(snapshot)
            moduleBreakAudioScene.update(snapshot)
            interpolator.offer(snapshot, nowNanos)
            volleyTimeline.offer(snapshot, nowNanos)
            combatAudioTimeline.offer(snapshot, nowNanos)
            destructionTimeline.offer(snapshot, nowNanos)
        }
        combatAudioTimeline.sample(nowNanos)
        return ClientSnapshotFrame(
            snapshot = interpolator.sample(nowNanos),
            activeShots = volleyTimeline.sample(nowNanos),
            destructions = destructionTimeline.sample(nowNanos),
        )
    }
}
