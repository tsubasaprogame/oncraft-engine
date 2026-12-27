package org.oncraft.runtime.mode

import org.oncraft.event.model.EventBus
import java.util.TreeMap

/**
 * Owns registered [ModeRuntime]s and decides which one is active and which ones
 * simulate in the background.
 *
 * The host is single-threaded and caller-driven. It has no timer, thread or
 * global registry: [step] takes the host tick from the caller and never reads a
 * wall clock.
 *
 * ## Ordering
 *
 * Registered modes live in a [TreeMap] keyed by [RuntimeModeId], so
 * [modes], step results and diagnostics are always sorted by id, independent of
 * registration order. Suspended modes use the same stable ordering.
 *
 * ## Lifecycle
 *
 * - [register] creates a mode. The first registered mode is not activated
 *   implicitly; call [activate] (or pass `activate = true`).
 * - [activate] promotes a mode to [ModeRole.ACTIVE]. The previous active mode
 *   becomes [ModeRole.BACKGROUND] and keeps its ECS state.
 * - [suspend] removes a mode from simulation entirely. Suspending the active
 *   mode clears the active slot; [resume] restores it when the slot is still
 *   free, otherwise the resumed mode becomes background.
 * - [remove] closes the mode, unsubscribes all listeners and drops its state.
 *
 * Switching roles never resets a mode's ECS world, components or entity ids. It
 * only resets cadence so the newly promoted mode runs on the next host step.
 */
class ModeHost(
    private val eventBus: EventBus,
) : AutoCloseable {

    private val runtimes = TreeMap<RuntimeModeId, ModeRuntime>()
    private val suspended = TreeMap<RuntimeModeId, Boolean>()
    private var activeMode: RuntimeModeId? = null
    private var lastTick: Long? = null
    private var lastReport: ModeStepReport? = null
    private var closed = false

    /** Currently active mode, or `null` when nothing is active. */
    val active: RuntimeModeId? get() = activeMode

    /** Last report produced by [step], or `null`. */
    val report: ModeStepReport? get() = lastReport

    /** Last host tick passed to [step], or `null`. */
    val tick: Long? get() = lastTick

    /**
     * Registers a new mode.
     *
     * [configure] runs immediately, before the mode can be ticked, so systems
     * and subscriptions are created while the schedule is still mutable. When
     * [activate] is true and no mode is active, the new mode becomes active.
     *
     * @throws ModeException [ModeErrorCode.DUPLICATE_MODE] for an existing id.
     */
    fun register(
        config: RuntimeModeConfig,
        activate: Boolean = false,
        configure: (ModeRuntime) -> Unit = {},
    ): ModeRuntime {
        ensureOpen()
        if (runtimes.containsKey(config.id)) {
            throw ModeException(
                ModeErrorCode.DUPLICATE_MODE,
                "Mode '${config.id}' is already registered",
            )
        }
        val runtime = ModeRuntime(config, eventBus)
        runtimes[config.id] = runtime
        try {
            configure(runtime)
            if (activate && activeMode == null) {
                activate(config.id)
            }
        } catch (failure: Throwable) {
            if (runtimes[config.id] === runtime) {
                runtimes.remove(config.id)
                suspended.remove(config.id)
                if (activeMode == config.id) {
                    activeMode = null
                }
                runtime.close()
            }
            throw failure
        }
        return runtime
    }

    /** Registered mode ids sorted by id. */
    fun modes(): List<RuntimeModeId> = runtimes.keys.toList()

    /** Registered configs sorted by mode id. */
    fun configs(): List<RuntimeModeConfig> =
        runtimes.values.map { it.config }

    /** Returns the registered runtime for [id] or `null`. */
    fun mode(id: RuntimeModeId): ModeRuntime? = runtimes[id]

    /** Returns the registered runtime for [id] or throws `UNKNOWN_MODE`. */
    fun requireMode(id: RuntimeModeId): ModeRuntime = runtimeFor(id)

    /** True when [id] is registered and currently suspended. */
    fun isSuspended(id: RuntimeModeId): Boolean = suspended.containsKey(id)

    /**
     * Makes [id] the active mode.
     *
     * The previous active mode becomes background. A suspended mode is resumed
     * by activation. Activating the current active mode is a no-op.
     *
     * @throws ModeException [ModeErrorCode.UNKNOWN_MODE] for an unregistered id.
     */
    fun activate(id: RuntimeModeId) {
        ensureOpen()
        val runtime = runtimeFor(id)
        if (activeMode == id) return

        activeMode?.let { previousId ->
            val previous = runtimes[previousId]
            if (previous != null && !suspended.containsKey(previousId)) {
                previous.role = ModeRole.BACKGROUND
            }
        }

        suspended.remove(id)
        runtime.role = ModeRole.ACTIVE
        runtime.resetCadence()
        activeMode = id
    }

    /**
     * Suspends [id]: no ECS tick, no render, no scoped events.
     *
     * Suspending the active mode clears the active slot. Suspending an already
     * suspended mode is a no-op.
     *
     * @throws ModeException [ModeErrorCode.UNKNOWN_MODE] for an unregistered id.
     */
    fun suspend(id: RuntimeModeId) {
        ensureOpen()
        val runtime = runtimeFor(id)
        if (suspended.containsKey(id)) return
        val wasActive = activeMode == id
        suspended[id] = wasActive
        runtime.role = ModeRole.SUSPENDED
        runtime.resetCadence()
        if (wasActive) {
            activeMode = null
        }
    }

    /**
     * Resumes a suspended [id].
     *
     * If it was the active mode before suspension and the active slot is still
     * free, it becomes active again; otherwise it returns as background. A mode
     * that is not suspended is left unchanged.
     *
     * @throws ModeException [ModeErrorCode.UNKNOWN_MODE] for an unregistered id.
     */
    fun resume(id: RuntimeModeId) {
        ensureOpen()
        val runtime = runtimeFor(id)
        val wasActive = suspended.remove(id) ?: return
        if (wasActive && activeMode == null) {
            runtime.role = ModeRole.ACTIVE
            activeMode = id
        } else {
            runtime.role = ModeRole.BACKGROUND
        }
        runtime.resetCadence()
    }

    /**
     * Removes [id], closes its subscriptions and drops its ECS state.
     *
     * Removing the active mode leaves the active slot empty; no other mode is
     * promoted implicitly. Removing an already removed id throws `UNKNOWN_MODE`.
     */
    fun remove(id: RuntimeModeId) {
        ensureOpen()
        val runtime = runtimes.remove(id) ?: throw ModeException(
            ModeErrorCode.UNKNOWN_MODE,
            "Mode '$id' is not registered",
        )
        suspended.remove(id)
        if (activeMode == id) {
            activeMode = null
        }
        runtime.close()
    }

    /**
     * Steps every registered mode for [tick].
     *
     * - Active mode: [RuntimeModeConfig.tickEveryTicks].
     * - Background mode: [RuntimeModeConfig.backgroundTickEveryTicks] (`null`
     *   means it does not simulate while background).
     * - Suspended and [RenderPolicy.PAUSED] modes: never tick.
     *
     * Results are sorted by mode id. [ModeStepReport.eventCounts] is the delta of
     * successful scoped publications during this step and contains only modes
     * with a positive delta.
     *
     * @throws ModeException [ModeErrorCode.INVALID_TICK] when [tick] is lower
     *   than the previous host tick.
     */
    fun step(tick: Long): ModeStepReport {
        ensureOpen()
        val previousTick = lastTick
        if (previousTick != null && tick < previousTick) {
            throw ModeException(
                ModeErrorCode.INVALID_TICK,
                "Host tick must be non-decreasing: previous=$previousTick, next=$tick",
            )
        }
        lastTick = tick

        val before = eventCountSnapshot()
        val results = ArrayList<ModeTickResult>(runtimes.size)
        for ((id, runtime) in runtimes) {
            if (suspended.containsKey(id)) {
                results += ModeTickResult(
                    mode = id,
                    role = ModeRole.SUSPENDED,
                    ticked = false,
                    ecsTicked = false,
                    systemsRun = 0,
                    appliedCommands = 0,
                    renderAllowed = false,
                )
                continue
            }
            val expectedRole = if (activeMode == id) ModeRole.ACTIVE else ModeRole.BACKGROUND
            if (runtime.role != expectedRole) {
                runtime.role = expectedRole
            }
            results += runtime.tick(tick)
        }

        val deltas = TreeMap<RuntimeModeId, Int>()
        val after = eventCountSnapshot()
        for (id in runtimes.keys) {
            val delta = ((after[id] ?: 0L) - (before[id] ?: 0L)).toInt()
            if (delta > 0) deltas[id] = delta
        }
        val enriched = results.map { result ->
            result.copy(eventsPublished = deltas[result.mode] ?: 0)
        }
        val report = ModeStepReport(
            tick = tick,
            activeMode = activeMode,
            ticksRun = enriched.count { it.ticked },
            renderAllowed = activeMode
                ?.let { enriched.firstOrNull { result -> result.mode == it } }
                ?.renderAllowed ?: false,
            results = enriched,
            eventCounts = deltas,
        )
        lastReport = report
        return report
    }

    /**
     * True when [id] is the active mode, advanced on [tick], and its render
     * policy permits publication. Background, suspended, headless, paused,
     * skipped and unregistered modes are always false.
     */
    fun canPublish(id: RuntimeModeId, tick: Long): Boolean {
        if (id != activeMode) return false
        val runtime = runtimes[id] ?: return false
        if (suspended.containsKey(id)) return false
        if (runtime.lastTick != tick) return false
        return runtime.isRenderAllowed(tick)
    }

    /** [canPublish] using the last host tick; false before the first step. */
    fun canPublish(id: RuntimeModeId): Boolean {
        val tick = lastTick ?: return false
        return canPublish(id, tick)
    }

    /** Render publication plan for [tick]; at most the active mode is listed. */
    fun renderPlan(tick: Long): RenderPlan {
        val runtime = activeMode?.let { runtimes[it] }
        val allowed = runtime != null &&
            !suspended.containsKey(runtime.id) &&
            runtime.lastTick == tick &&
            runtime.isRenderAllowed(tick)
        return RenderPlan(
            tick = tick,
            activeMode = activeMode,
            policy = runtime?.config?.renderPolicy,
            publications = if (allowed && activeMode != null) listOf(activeMode!!) else emptyList(),
        )
    }

    /** [renderPlan] for the last host tick; empty before the first step. */
    fun renderPlan(): RenderPlan {
        val tick = lastTick
            ?: return RenderPlan(
                tick = null,
                activeMode = activeMode,
                policy = activeMode?.let { runtimes[it]?.config?.renderPolicy },
                publications = emptyList(),
            )
        return renderPlan(tick)
    }

    /** Deterministic diagnostics snapshot, modes sorted by id. */
    fun stats(): ModeHostStats {
        val modeStats = runtimes.values.map { it.stats() }
        return ModeHostStats(
            lastTick = lastTick,
            activeMode = activeMode,
            modes = modeStats,
            subscriptionCount = modeStats.sumOf { it.subscriptions },
            renderPlan = renderPlan(),
        )
    }

    /** Closes every mode and releases all mode-owned subscriptions. */
    override fun close() {
        if (closed) return
        closed = true
        for (runtime in runtimes.values) {
            runtime.close()
        }
        runtimes.clear()
        suspended.clear()
        activeMode = null
        lastReport = null
    }

    private fun eventCountSnapshot(): TreeMap<RuntimeModeId, Long> {
        val snapshot = TreeMap<RuntimeModeId, Long>()
        for ((id, runtime) in runtimes) {
            snapshot[id] = runtime.events.eventsPublished
        }
        return snapshot
    }

    private fun runtimeFor(id: RuntimeModeId): ModeRuntime =
        runtimes[id] ?: throw ModeException(
            ModeErrorCode.UNKNOWN_MODE,
            "Mode '$id' is not registered",
        )

    private fun ensureOpen() {
        if (closed) {
            throw ModeException(ModeErrorCode.MODE_CLOSED, "ModeHost is closed")
        }
    }
}
