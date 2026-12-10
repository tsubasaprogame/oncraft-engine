package org.oncraft.engine

/**
 * A named collection of plugins installed together as one root set.
 *
 * Groups are only a composition helper: every member is registered in the same
 * [EngineApp.Builder] scope as a plugin added with
 * [EngineApp.Builder.addPlugin]. Duplicate ids, dependencies and the lexical
 * Kahn tie-break therefore work exactly as for loose roots. A group has no id
 * of its own and is not reported as an installed plugin.
 *
 * ```kotlin
 * val app = EngineApp.builder()
 *     .addPlugins(PluginGroup.of(AssetsPlugin(), WorldPlugin(), RenderPlugin()))
 *     .build()
 * ```
 */
fun interface PluginGroup {
    fun plugins(): List<EnginePlugin>

    companion object {
        /** Creates a group from an explicit plugin list. */
        fun of(vararg plugins: EnginePlugin): PluginGroup = PluginGroup { plugins.toList() }
    }
}
