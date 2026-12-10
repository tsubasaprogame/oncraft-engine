package org.oncraft.runtime.mode

/**
 * Render/publication semantics of a runtime mode.
 *
 * A policy is a gate for *publishing render snapshots*, not a GPU feature. The
 * renderer and the versioned render contract are untouched; a host asks the
 * [ModeHost] whether it may publish and skips the bridge call when the answer is
 * false.
 */
enum class RenderPolicy {
    /**
     * The active mode may publish a render snapshot on every host tick at which
     * it is stepped. Background modes never render, even when this policy is
     * configured.
     */
    FULL,

    /**
     * Like [FULL], but the active mode publishes only on ticks that satisfy
     * `tick % renderEveryTicks == 0`. [RuntimeModeConfig.renderEveryTicks]
     * defaults to 4, so ticks `0, 4, 8, ...` are publishable. Ticks are the
     * host's deterministic tick counter; no wall clock is involved.
     */
    THROTTLED,

    /**
     * The mode may run ECS and publish events while active, but never produces
     * render snapshots. This is the intended policy for background pocket-world
     * simulation.
     */
    HEADLESS,

    /**
     * The mode is paused: it neither ticks its ECS nor publishes render output,
     * regardless of whether it is the active mode. Subscriptions are kept until
     * the mode is closed or resumed.
     */
    PAUSED,
}

/**
 * Deterministic description of which mode may publish a render snapshot for
 * one tick.
 *
 * [publications] contains at most the active mode and is sorted by id. A host
 * should publish only when [publishAllowed] is true and should use the returned
 * ids instead of re-deriving the policy.
 */
data class RenderPlan(
    /** Host tick this plan was computed for, or `null` before the first step. */
    val tick: Long?,
    val activeMode: RuntimeModeId?,
    val policy: RenderPolicy?,
    val publications: List<RuntimeModeId>,
) {
    val publishAllowed: Boolean get() = publications.isNotEmpty()

    fun allows(id: RuntimeModeId): Boolean = id in publications
}
