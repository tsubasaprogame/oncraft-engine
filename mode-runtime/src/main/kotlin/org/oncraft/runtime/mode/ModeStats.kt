package org.oncraft.runtime.mode

import org.oncraft.ecs.EcsWorldStats

/**
 * Deterministic diagnostics snapshot of one mode.
 *
 * [ecs] is `null` when [RuntimeModeConfig.ecsEnabled] is false. [steps] counts
 * ticks on which this mode advanced; it is not reset by mode switches.
 * [subscriptions] counts currently active event subscriptions owned by the
 * mode. [eventsPublished] counts scoped publications accepted while active.
 */
data class ModeRuntimeStats(
    val mode: RuntimeModeId,
    val role: ModeRole,
    val tickEveryTicks: Int,
    val backgroundTickEveryTicks: Int?,
    val renderPolicy: RenderPolicy,
    val ecsEnabled: Boolean,
    val ecs: EcsWorldStats?,
    val steps: Long,
    val lastStepTick: Long?,
    val subscriptions: Int,
    val eventsPublished: Long,
) {
    /** Multi-line, timestamp-free representation; stable for equal snapshots. */
    fun toText(): String = buildString {
        appendLine("mode: $mode")
        appendLine("  role: $role")
        appendLine("  cadence: active=$tickEveryTicks background=${backgroundTickEveryTicks ?: "off"}")
        appendLine("  render policy: $renderPolicy")
        appendLine("  ecs enabled: $ecsEnabled")
        appendLine("  steps: $steps")
        appendLine("  last step tick: ${lastStepTick ?: "-"}")
        appendLine("  subscriptions: $subscriptions")
        appendLine("  events published: $eventsPublished")
        if (ecs == null) {
            appendLine("  ecs: none")
        } else {
            appendLine("  ecs alive entities: ${ecs.aliveEntities}")
            appendLine("  ecs systems: ${ecs.registeredSystems.joinToString(", ")}")
        }
    }.trimEnd()
}

/**
 * Deterministic diagnostics snapshot of a [ModeHost].
 *
 * [modes] is sorted by [RuntimeModeId]. [renderPlan] is computed for
 * [lastTick] (an empty plan before the first step).
 */
data class ModeHostStats(
    val lastTick: Long?,
    val activeMode: RuntimeModeId?,
    val modes: List<ModeRuntimeStats>,
    val subscriptionCount: Int,
    val renderPlan: RenderPlan,
) {
    fun toText(): String = buildString {
        appendLine("mode host")
        appendLine("  last tick: ${lastTick ?: "-"}")
        appendLine("  active mode: ${activeMode ?: "-"}")
        appendLine("  modes: ${modes.size}")
        for (mode in modes) {
            appendLine("  - ${mode.mode} (${mode.role})")
        }
        appendLine("  subscriptions: $subscriptionCount")
        appendLine("  render publications: ${renderPlan.publications.joinToString(", ").ifEmpty { "-" }}")
    }.trimEnd()
}
