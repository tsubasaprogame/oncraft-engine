package org.oncraft.net.mode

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
)
