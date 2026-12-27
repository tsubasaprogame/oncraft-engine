package org.oncraft.runtime.mode

import org.oncraft.core.errors.Result
import org.oncraft.ecs.EcsCommands
import org.oncraft.ecs.EcsFrame
import org.oncraft.ecs.EcsRunner
import org.oncraft.ecs.EcsSchedule
import org.oncraft.ecs.EcsSystem
import org.oncraft.ecs.EcsWorld
import org.oncraft.event.model.EventBus
import org.oncraft.event.model.EventListener
import org.oncraft.event.model.GameEvent

/**
 * Handle returned by [ModeRuntime.subscribe].
 *
 * Closing the handle unsubscribes the listener from the mode-local event bus.
 * Handles are idempotent and belong to exactly one mode.
 */
class ModeSubscription internal constructor(
    val mode: RuntimeModeId,
    val typeName: String,
    private val unsubscribe: () -> Unit,
) : AutoCloseable {

    var isActive: Boolean = true
        private set

    override fun close() {
        if (!isActive) return
        isActive = false
        unsubscribe()
    }

    /** Alias for [close]; both names are provided for host ergonomics. */
    fun dispose() = close()
}

/**
 * One registered runtime mode: its own ECS, event subscriptions and cadence.
 *
 * A mode never touches a global ECS or a global scheduler. When
 * [RuntimeModeConfig.ecsEnabled] is true it owns a fresh [EcsWorld],
 * [EcsSchedule] and [EcsRunner], and [tick] crosses the single deterministic
 * command boundary `systems -> flush` exactly like [EcsRunner.step].
 *
 * Mode instances are created and owned by [ModeHost]. Systems must be added
 * before the first tick: [EcsSchedule] freezes on the first step.
 *
 * ```kotlin
 * val runtime = host.register(RuntimeModeConfig(RuntimeModeId("SHOOTER")))
 * runtime.world!!.create()
 * runtime.addSystem("movement") { frame -> /* ... */ }
 * ```
 */
class ModeRuntime internal constructor(
    val config: RuntimeModeConfig,
    eventBus: EventBus,
) : AutoCloseable {

    val id: RuntimeModeId get() = config.id

    val world: EcsWorld?
    val schedule: EcsSchedule?
    val runner: EcsRunner?

    var role: ModeRole = ModeRole.BACKGROUND
        internal set

    private var closed = false
    private var steps = 0L
    private var lastSteppedTick: Long? = null
    private var tickAction: ((Long) -> Unit)? = null
    private val subscriptions = ArrayList<ModeSubscription>()

    private val eventScope = ModeEventScope(id, eventBus) {
        !closed && role == ModeRole.ACTIVE && config.renderPolicy != RenderPolicy.PAUSED
    }

    init {
        if (config.ecsEnabled) {
            val ecsWorld = EcsWorld()
            val ecsSchedule = EcsSchedule()
            world = ecsWorld
            schedule = ecsSchedule
            runner = EcsRunner(ecsWorld, ecsSchedule)
        } else {
            world = null
            schedule = null
            runner = null
        }
    }

    /** True after [close]; a closed mode cannot be ticked or subscribed to. */
    val isClosed: Boolean get() = closed

    /** Number of ticks on which this mode actually advanced. */
    val tickCount: Long get() = steps

    /** Last host tick on which this mode advanced, or `null`. */
    val lastTick: Long? get() = lastSteppedTick

    /** Mode-local event routing surface. */
    val events: ModeEventScope get() = eventScope

    /**
     * Registers a system in this mode's schedule.
     *
     * @throws ModeException [ModeErrorCode.INVALID_CONFIG] when ECS is disabled
     *   or [systemId] is blank.
     * @throws org.oncraft.ecs.EcsException when the schedule is frozen or the id
     *   is already registered.
     */
    fun addSystem(systemId: String, action: (EcsFrame) -> Unit) {
        ensureOpen()
        val target = schedule ?: throw ModeException(
            ModeErrorCode.INVALID_CONFIG,
            "ECS is disabled for mode '$id'",
        )
        if (systemId.isBlank()) {
            throw ModeException(
                ModeErrorCode.INVALID_CONFIG,
                "ECS system id must not be blank for mode '$id'",
            )
        }
        target.add(systemId, action)
    }

    /** Registers an already-built [EcsSystem] in this mode's schedule. */
    fun addSystem(system: EcsSystem) {
        ensureOpen()
        val target = schedule ?: throw ModeException(
            ModeErrorCode.INVALID_CONFIG,
            "ECS is disabled for mode '$id'",
        )
        target.add(system)
    }

    /**
     * Registers caller-owned non-ECS simulation logic for this mode.
     *
     * The action runs only on ticks when this mode is due (respecting role/cadence/suspend/pause)
     * and never creates ECS state. Replaces any previously registered action.
     */
    fun onTick(action: (Long) -> Unit) {
        ensureOpen()
        tickAction = action
    }

    /**
     * Subscribes to [typeName] on the mode-local bus.
     *
     * Events published through [publish] by this same mode are delivered here;
     * events from other modes are not. The subscription survives role switches
     * but is released by [close] or by closing the returned handle.
     *
     * @throws ModeException [ModeErrorCode.SUBSCRIPTION_LIMIT] when
     *   [RuntimeModeConfig.maxSubscriptions] would be exceeded.
     */
    fun subscribe(typeName: String, listener: EventListener): ModeSubscription {
        ensureOpen()
        pruneSubscriptions()
        if (subscriptions.size >= config.maxSubscriptions) {
            throw ModeException(
                ModeErrorCode.SUBSCRIPTION_LIMIT,
                "Mode '$id' already has ${subscriptions.size} subscriptions " +
                    "(limit ${config.maxSubscriptions})",
            )
        }
        val unsubscribe = eventScope.subscribe(typeName, listener)
        val subscription = ModeSubscription(id, typeName, unsubscribe)
        subscriptions += subscription
        return subscription
    }

    /** Subscribes to every event on the mode-local bus. */
    fun subscribe(listener: EventListener): ModeSubscription {
        ensureOpen()
        pruneSubscriptions()
        if (subscriptions.size >= config.maxSubscriptions) {
            throw ModeException(
                ModeErrorCode.SUBSCRIPTION_LIMIT,
                "Mode '$id' already has ${subscriptions.size} subscriptions " +
                    "(limit ${config.maxSubscriptions})",
            )
        }
        val unsubscribe = eventScope.subscribe(listener)
        val subscription = ModeSubscription(id, "*", unsubscribe)
        subscriptions += subscription
        return subscription
    }

    /**
     * Publishes [event] through this mode's scope.
     *
     * Only the active, non-paused mode can publish. See [ModeEventScope.publish].
     */
    fun publish(event: GameEvent): Result<Unit> = eventScope.publish(event)

    /** Number of active subscriptions owned by this mode. */
    fun subscriptionCount(): Int {
        pruneSubscriptions()
        return subscriptions.size
    }

    /**
     * Advances this mode for [tick] when its current [role] cadence is due.
     *
     * Active modes use [RuntimeModeConfig.tickEveryTicks]; background modes use
     * [RuntimeModeConfig.backgroundTickEveryTicks] (`null` means never).
     * Suspended modes and [RenderPolicy.PAUSED] never tick. The first tick after
     * registration, activation or resume runs immediately; demotion to
     * background keeps the previous cadence origin.
     *
     * Host ticks must be non-decreasing; [ModeHost.step] enforces that before
     * calling this method.
     */
    fun tick(tick: Long): ModeTickResult {
        ensureOpen()
        val currentRole = role
        val policyAllows = isRenderAllowed(tick)
        val interval = intervalFor(currentRole)
        val due = interval != null &&
            config.renderPolicy != RenderPolicy.PAUSED &&
            !closed &&
            (lastSteppedTick == null || tick - lastSteppedTick!! >= interval)
        if (!due) {
            return ModeTickResult(
                mode = id,
                role = currentRole,
                ticked = false,
                ecsTicked = false,
                systemsRun = 0,
                appliedCommands = 0,
                renderAllowed = false,
            )
        }

        lastSteppedTick = tick
        steps++
        tickAction?.invoke(tick)
        val ecsResult = runner?.step(tick)
        return ModeTickResult(
            mode = id,
            role = currentRole,
            ticked = true,
            ecsTicked = ecsResult != null,
            systemsRun = ecsResult?.systemsRun ?: 0,
            appliedCommands = ecsResult?.appliedCommands ?: 0,
            renderAllowed = policyAllows,
        )
    }

    /**
     * True when [RenderPolicy] permits this mode to publish a render snapshot
     * for [tick]. Only the active role can render; background, suspended and
     * closed modes are always false.
     */
    fun isRenderAllowed(tick: Long): Boolean {
        if (closed || role != ModeRole.ACTIVE) return false
        return when (config.renderPolicy) {
            RenderPolicy.FULL -> true
            RenderPolicy.THROTTLED ->
                Math.floorMod(tick, config.renderEveryTicks.toLong()) == 0L
            RenderPolicy.HEADLESS, RenderPolicy.PAUSED -> false
        }
    }

    /** Deterministic diagnostics snapshot for this mode. */
    fun stats(): ModeRuntimeStats = ModeRuntimeStats(
        mode = id,
        role = role,
        tickEveryTicks = config.tickEveryTicks,
        backgroundTickEveryTicks = config.backgroundTickEveryTicks,
        renderPolicy = config.renderPolicy,
        ecsEnabled = config.ecsEnabled,
        ecs = runner?.stats(),
        steps = steps,
        lastStepTick = lastSteppedTick,
        subscriptions = subscriptionCount(),
        eventsPublished = eventScope.eventsPublished,
    )

    /**
     * Releases every subscription owned by this mode and closes its event
     * scope. ECS state is retained in memory until the mode object is dropped;
     * this method never touches a global bus or global ECS.
     */
    override fun close() {
        if (closed) return
        closed = true
        tickAction = null
        for (subscription in subscriptions) {
            subscription.close()
        }
        subscriptions.clear()
        eventScope.close()
    }

    /** Alias for [close]. */
    fun dispose() = close()

    /** Resets cadence so the next host step runs this mode immediately. */
    internal fun resetCadence() {
        lastSteppedTick = null
    }

    private fun intervalFor(currentRole: ModeRole): Int? = when (currentRole) {
        ModeRole.ACTIVE -> config.tickEveryTicks
        ModeRole.BACKGROUND -> config.backgroundTickEveryTicks
        ModeRole.SUSPENDED -> null
    }

    private fun pruneSubscriptions() {
        subscriptions.removeAll { !it.isActive }
    }

    private fun ensureOpen() {
        if (closed) {
            throw ModeException(
                ModeErrorCode.MODE_CLOSED,
                "Mode '$id' is closed",
            )
        }
    }
}
