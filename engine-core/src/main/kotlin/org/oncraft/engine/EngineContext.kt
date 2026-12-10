package org.oncraft.engine

/**
 * Installation surface handed to an [EnginePlugin].
 *
 * A context is valid only during [EnginePlugin.install]. It is closed by the
 * engine when install returns, so plugins must not retain it. Both plugin and
 * system ids are global: duplicates are rejected.
 *
 * Services provided here live for the lifetime of the built [EngineApp]. The
 * registry membership is frozen after build; the service objects themselves
 * remain owned by their plugins and are not deep-copied.
 */
class EngineContext internal constructor(
    private val pluginId: String,
    private val registerPlugin: (EnginePlugin) -> Unit,
    private val registerSystem: (ScheduledSystem) -> Unit,
    private val services: ServiceStore,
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
     * Registers every member of [group] as a plugin, as if they were added with
     * [addPlugin] one by one.
     */
    fun addPlugins(group: PluginGroup) {
        ensureActive()
        for (plugin in group.plugins()) {
            registerPlugin(plugin)
        }
    }

    /** Registers [plugins] in argument order; ids must be unique. */
    fun addPlugins(vararg plugins: EnginePlugin) {
        ensureActive()
        for (plugin in plugins) {
            registerPlugin(plugin)
        }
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

    /**
     * Publishes [service] under the unqualified key for [T].
     *
     * Use an explicit [ServiceKey] for generic services or for several
     * instances of the same type. The runtime class must match the key type.
     */
    inline fun <reified T : Any> provide(service: T) {
        provide(ServiceKey.of<T>(), service)
    }

    /**
     * Publishes [service] under [key].
     *
     * @throws EngineConfigurationException when the context is closed, the
     *   service does not match the key type, or the key is already provided.
     */
    fun <T : Any> provide(key: ServiceKey<T>, service: T) {
        ensureActive()
        if (!key.type.java.isInstance(service)) {
            throw EngineConfigurationException(
                "Plugin '$pluginId' cannot provide service for key '$key': " +
                    "expected ${key.type.java.name}, got ${service.javaClass.name}",
            )
        }
        services.put(key, service)
    }

    /** Returns the service published for [T] or throws if it is missing. */
    inline fun <reified T : Any> require(): T = require(ServiceKey.of<T>())

    /**
     * Returns the service published for [key].
     *
     * @throws EngineConfigurationException when the context is closed or no
     *   service is registered for [key].
     */
    fun <T : Any> require(key: ServiceKey<T>): T {
        ensureActive()
        val service = services.get(key)
            ?: throw EngineConfigurationException(
                "Plugin '$pluginId' requires service '$key' but it is not registered",
            )
        @Suppress("UNCHECKED_CAST")
        return service as T
    }

    /** Returns the service published for [T], or `null` when absent. */
    inline fun <reified T : Any> getOrNull(): T? = getOrNull(ServiceKey.of<T>())

    /**
     * Returns the service published for [key], or `null` when absent.
     *
     * @throws EngineConfigurationException when the context is closed.
     */
    fun <T : Any> getOrNull(key: ServiceKey<T>): T? {
        ensureActive()
        @Suppress("UNCHECKED_CAST")
        return services.get(key) as T?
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
