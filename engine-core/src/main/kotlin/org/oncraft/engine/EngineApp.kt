package org.oncraft.engine

import java.util.PriorityQueue

/**
 * An installed plugin set and its deterministic [Schedule].
 *
 * Building installs every plugin exactly once in dependency order. The result
 * is immutable: systems cannot be added after [Builder.build] returns.
 * Execution itself is single-threaded; see [Schedule].
 */
class EngineApp private constructor(
    val installedPlugins: List<EnginePlugin>,
    val schedule: Schedule,
) {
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

        /**
         * Resolves plugin order and installs every registered plugin.
         *
         * Plugins added from [EngineContext.addPlugin] extend the graph while
         * the app is being built. Order is deterministic: Kahn's algorithm
         * with plugin ids as the tie-breaker.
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

            while (true) {
                val remaining = registry.ids().filter { it !in installedIds }
                if (remaining.isEmpty()) break

                val nextId = Topology.next(registry, remaining, installedIds)
                val plugin = registry.get(nextId)
                val context = EngineContext(
                    registerPlugin = registry::register,
                    registerSystem = { system ->
                        if (!systemIds.add(system.id)) {
                            throw EngineConfigurationException(
                                "Duplicate system id '${system.id}'",
                            )
                        }
                        systems += system
                    },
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
