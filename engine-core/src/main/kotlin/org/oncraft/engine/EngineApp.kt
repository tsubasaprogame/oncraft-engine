package org.oncraft.engine

import java.util.PriorityQueue

/**
 * An installed plugin set, its deterministic [Schedule] and its services.
 *
 * Building installs every plugin exactly once in dependency order. The result
 * is immutable: systems and services cannot be added after [Builder.build]
 * returns. Execution itself is single-threaded; see [Schedule].
 */
class EngineApp private constructor(
    val installedPlugins: List<EnginePlugin>,
    private val pluginDescriptors: List<EnginePluginDescriptor>,
    private val serviceMap: Map<ServiceKey<*>, Any>,
    val schedule: Schedule,
) {
    /** Installed plugins in install order, with their captured metadata. */
    val installedPluginDescriptors: List<EnginePluginDescriptor> get() = pluginDescriptors

    /** Returns the service registered for [key] or throws when it is missing. */
    fun <T : Any> service(key: ServiceKey<T>): T {
        val service = serviceMap[key]
            ?: throw EngineConfigurationException(
                "Required service '$key' is not registered",
            )
        @Suppress("UNCHECKED_CAST")
        return service as T
    }

    /** Reified convenience for [service]; keys are type-safe. */
    inline fun <reified T : Any> service(): T = service(ServiceKey.of<T>())

    /** Returns the service registered for [key], or `null` when absent. */
    fun <T : Any> serviceOrNull(key: ServiceKey<T>): T? {
        @Suppress("UNCHECKED_CAST")
        return serviceMap[key] as T?
    }

    /** Reified convenience for [serviceOrNull]. */
    inline fun <reified T : Any> serviceOrNull(): T? = serviceOrNull(ServiceKey.of<T>())

    /**
     * Read-only view of every service in provider order.
     *
     * The map is unmodifiable; the service objects themselves remain owned by
     * their plugins.
     */
    fun services(): Map<ServiceKey<*>, Any> = serviceMap

    /**
     * Snapshot for bootstrap logs and tests: installed descriptors, systems per
     * phase in execution order, and registered service keys.
     */
    fun diagnostics(): EngineDiagnostics {
        val systemsByPhase = Phase.entries.associateWith { phase ->
            schedule.systems(phase).map { system ->
                EngineSystemInfo(
                    id = system.id,
                    phase = system.phase,
                    order = system.order,
                    suspending = system.isSuspending,
                )
            }
        }
        return EngineDiagnostics(
            plugins = pluginDescriptors,
            systemsByPhase = systemsByPhase,
            services = serviceMap.keys.map { it.toString() },
        )
    }

    /** Runs [Phase.Startup] systems once, after the app is built. */
    fun start(frame: FrameContext) = schedule.runPhase(Phase.Startup, frame)

    /** Suspend counterpart of [start] for schedules that contain suspend systems. */
    suspend fun startSuspend(frame: FrameContext) = schedule.runPhaseSuspend(Phase.Startup, frame)

    fun runPhase(phase: Phase, frame: FrameContext) = schedule.runPhase(phase, frame)

    /** Suspend counterpart of [runPhase]. */
    suspend fun runPhaseSuspend(phase: Phase, frame: FrameContext) =
        schedule.runPhaseSuspend(phase, frame)

    /** Runs one frame: Input → Command → Simulation → PostSimulation → Extraction. */
    fun runFrame(frame: FrameContext) = schedule.runFrame(frame)

    /** Suspend counterpart of [runFrame] for schedules that contain suspend systems. */
    suspend fun runFrameSuspend(frame: FrameContext) = schedule.runFrameSuspend(frame)

    /** Runs [Phase.Shutdown] systems once, when the app is closing. */
    fun shutdown(frame: FrameContext) = schedule.runPhase(Phase.Shutdown, frame)

    /** Suspend counterpart of [shutdown]. */
    suspend fun shutdownSuspend(frame: FrameContext) =
        schedule.runPhaseSuspend(Phase.Shutdown, frame)

    /** Collects root plugins and builds a validated, fully installed app. */
    class Builder {
        private val roots = ArrayList<EnginePlugin>()

        /** Adds a root plugin. Duplicate ids are rejected immediately. */
        fun addPlugin(plugin: EnginePlugin): Builder {
            if (roots.any { it.id == plugin.id }) {
                throw EngineConfigurationException("Duplicate plugin id '${plugin.id}'")
            }
            roots += plugin
            return this
        }

        /** Adds every member of [group] as a root plugin, in declaration order. */
        fun addPlugins(group: PluginGroup): Builder {
            for (plugin in group.plugins()) {
                addPlugin(plugin)
            }
            return this
        }

        /** Adds [plugins] as root plugins, in argument order. */
        fun addPlugins(vararg plugins: EnginePlugin): Builder {
            for (plugin in plugins) {
                addPlugin(plugin)
            }
            return this
        }

        /**
         * Resolves plugin order and installs every registered plugin.
         *
         * Plugins added from [EngineContext.addPlugin] or
         * [EngineContext.addPlugins] extend the graph while the app is being
         * built. Order is deterministic: Kahn's algorithm with plugin ids as
         * the tie-breaker.
         *
         * Dependencies must refer to a plugin that is already registered when
         * the graph is validated. A root plugin therefore cannot depend on a
         * plugin that another plugin will add later during install; nested
         * plugins added together may depend on each other.
         */
        fun build(): EngineApp {
            val registry = PluginRegistry()
            roots.forEach(registry::register)

            val installed = ArrayList<EnginePlugin>()
            val installedIds = LinkedHashSet<String>()
            val systems = ArrayList<ScheduledSystem>()
            val systemIds = LinkedHashSet<String>()
            val services = ServiceStore()

            while (true) {
                val remaining = registry.ids().filter { it !in installedIds }
                if (remaining.isEmpty()) break

                val nextId = Topology.next(registry, remaining, installedIds)
                val plugin = registry.get(nextId)
                val context = EngineContext(
                    pluginId = plugin.id,
                    registerPlugin = registry::register,
                    registerSystem = { system ->
                        if (!systemIds.add(system.id)) {
                            throw EngineConfigurationException(
                                "Duplicate system id '${system.id}'",
                            )
                        }
                        systems += system
                    },
                    services = services,
                )
                try {
                    plugin.install(context)
                } finally {
                    context.close()
                }
                installed += plugin
                installedIds += plugin.id
            }

            return EngineApp(
                installedPlugins = installed.toList(),
                pluginDescriptors = installed.map { it.descriptor },
                serviceMap = services.snapshot(),
                schedule = Schedule(systems),
            )
        }
    }

    companion object {
        fun builder(): Builder = Builder()
    }
}

private class PluginRegistry {
    private val byId = LinkedHashMap<String, EnginePlugin>()

    fun register(plugin: EnginePlugin) {
        if (plugin.id.isBlank()) {
            throw EngineConfigurationException("Plugin id must not be blank")
        }
        if (plugin.dependencies.any { it.isBlank() }) {
            throw EngineConfigurationException(
                "Plugin '${plugin.id}' declares a blank dependency",
            )
        }
        val blankFeature = plugin.features.firstOrNull { it.isBlank() }
        if (blankFeature != null) {
            throw EngineConfigurationException(
                "Plugin '${plugin.id}' declares a blank feature tag",
            )
        }
        if (byId.containsKey(plugin.id)) {
            throw EngineConfigurationException("Duplicate plugin id '${plugin.id}'")
        }
        byId[plugin.id] = plugin
    }

    fun ids(): List<String> = byId.keys.toList()

    fun get(id: String): EnginePlugin = byId.getValue(id)
}

private object Topology {
    /**
     * Returns the next plugin id for Kahn's algorithm with a lexical tie-break.
     *
     * Dependencies of already-installed plugins are considered satisfied.
     * Missing dependencies and cycles are reported before the next install.
     */
    fun next(
        registry: PluginRegistry,
        remaining: List<String>,
        installed: Set<String>,
    ): String {
        val remainingSet = remaining.toSet()
        val indegree = LinkedHashMap<String, Int>()
        val dependents = LinkedHashMap<String, MutableList<String>>()
        for (id in remaining) {
            indegree[id] = 0
            dependents[id] = ArrayList()
        }

        for (id in remaining) {
            for (dependency in registry.get(id).dependencies) {
                if (dependency in installed) continue
                if (dependency !in remainingSet) {
                    throw EngineConfigurationException(
                        "Plugin '$id' depends on missing plugin '$dependency'",
                    )
                }
                indegree[id] = indegree.getValue(id) + 1
                dependents.getValue(dependency) += id
            }
        }

        val ready = PriorityQueue<String>()
        indegree.forEach { (id, degree) ->
            if (degree == 0) ready += id
        }

        val ordered = ArrayList<String>(remaining.size)
        while (ready.isNotEmpty()) {
            val id = ready.remove()
            ordered += id
            for (dependent in dependents.getValue(id)) {
                val degree = indegree.getValue(dependent) - 1
                indegree[dependent] = degree
                if (degree == 0) ready += dependent
            }
        }

        if (ordered.size != remaining.size) {
            val blocked = indegree.filterValues { it > 0 }.keys.sorted()
            throw EngineConfigurationException(
                "Plugin dependency cycle detected: ${blocked.joinToString(", ")}",
            )
        }
        return ordered.first()
    }
}
