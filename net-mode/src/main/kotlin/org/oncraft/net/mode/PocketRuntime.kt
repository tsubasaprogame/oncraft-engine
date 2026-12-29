package org.oncraft.net.mode

import org.oncraft.core.errors.OnCraftError
import org.oncraft.core.errors.Result

/** Optional engine-neutral per-pocket runtime hook owned by NetworkHost. */
interface PocketRuntime : AutoCloseable {
    /** Called only for an actual scheduled pocket step, before world movement step. */
    fun onPocketStep(context: PocketStepContext)

    /** Called exactly once on detach/unregister/shutdown. */
    override fun close() {}
}

/** Context supplied by NetworkHost for an actual scheduled pocket step. */
data class PocketStepContext(
    val pocketId: String,
    /** Upcoming local simulation tick for this pocket (world.tick + 1). */
    val localTick: Long,
    /** Monotonic global host/campaign tick for this step. */
    val hostTick: Long,
    private var stager: ((PocketEventDraft) -> Result<Unit>)? = null,
    private var active: (() -> Boolean)? = null,
) {
    /** True only while host staging window is active during callback. */
    fun canStageEvents(): Boolean = stager != null && active?.invoke() == true
    internal fun closeStaging() { stager = null; active = null }

    /**
     * Stages an authoritative event draft for commit if this scheduled step commits.
     * Host supplies source/tick metadata; only draft fields are accepted.
     */
    fun stageEvent(draft: PocketEventDraft): Result<Unit> =
        if (canStageEvents()) stager!!.invoke(draft) else Result.Failure(OnCraftError.ValidationError("Event staging is not active"))

}

/**
 * Opt-in runtime checkpoint contract for an authoritative pocket host.
 *
 * Implementations are read-only for capture: caller-thread at a committed quiescent tick,
 * no host object/context, no mutation/side effects. [checkpointTypeId] must be stable canonical
 * ASCII `[A-Za-z0-9._:-]` (1..96) and [checkpointSchemaVersion] a positive bounded version.
 * [captureCheckpointPayload] returns an opaque UTF-8 JSON-safe string payload whose schema is
 * caller-owned and versioned by [checkpointSchemaVersion].
 */
interface CheckpointablePocketRuntime : PocketRuntime {
    val checkpointTypeId: String
    val checkpointSchemaVersion: Int
    fun captureCheckpointPayload(): Result<String>
}

/**
 * Factory registered explicitly by typeId before a host binds. Restore must return a fresh distinct
 * runtime instance; ownership transfers to the host on successful restoration.
 */
fun interface PocketRuntimeCheckpointFactory {
    fun restore(snapshot: PocketRuntimeCheckpointSnapshot): Result<CheckpointablePocketRuntime>
}

