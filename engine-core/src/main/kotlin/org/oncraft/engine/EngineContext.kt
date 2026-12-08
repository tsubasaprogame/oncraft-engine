package org.oncraft.engine

/**
 * Installation surface handed to an [EnginePlugin].
 *
 * A context is valid only during [EnginePlugin.install]. It is closed by the
 * engine when install returns, so plugins must not retain it. Both plugin and
 * system ids are global: duplicates are rejected.
 */
class EngineContext internal constructor(
    private val registerPlugin: (EnginePlugin) -> Unit,
    private val registerSystem: (ScheduledSystem) -> Unit,
) {
    private var active = true

    /**
     * Registers a plugin that is installed after the current plugin.
     *
     * The engine re-validates the dependency graph before the next install, so
     * the added plugin may depend on installed or already-registered pending
     * plugins. Adding a plugin that is already known is an error.
     */
    fun addPlugin(plugin: EnginePlugin) {
        ensureActive()
        registerPlugin(plugin)
    }

    /**
     * Registers a system for [phase].
     *
     * Systems are executed in (phase, [order], [systemId]) order. Lower [order]
     * values run first inside a phase.
     *
     * @param systemId globally unique id; duplicates are rejected.
     */
    fun addSystem(
        phase: Phase,
        order: Int,
        systemId: String,
        system: (FrameContext) -> Unit,
    ) {
        ensureActive()
        if (systemId.isBlank()) {
            throw EngineConfigurationException("System id must not be blank")
        }
        registerSystem(ScheduledSystem(phase, order, systemId, system, null))
    }

    /**
     * Registers a suspending system for [phase].
     *
     * Runs in the same (phase, [order], [systemId]) order as [addSystem], but
     * only through a suspend schedule runner. Use this when the system must
     * call a suspend boundary (the live bridge command drain, for example)
     * without blocking the calling coroutine.
     */
    fun addSuspendSystem(
        phase: Phase,
        order: Int,
        systemId: String,
        system: suspend (FrameContext) -> Unit,
    ) {
        ensureActive()
        if (systemId.isBlank()) {
            throw EngineConfigurationException("System id must not be blank")
        }
        registerSystem(ScheduledSystem(phase, order, systemId, null, system))
    }

    internal fun close() {
        active = false
    }

    private fun ensureActive() {
        if (!active) {
            throw EngineConfigurationException(
                "EngineContext is only valid during EnginePlugin.install",
            )
        }
    }
}
