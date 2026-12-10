package org.oncraft.engine

internal class TestPlugin(
    override val id: String,
    override val dependencies: Set<String> = emptySet(),
    override val version: String = "",
    override val description: String = "",
    override val features: Set<String> = emptySet(),
    private val installer: (EngineContext) -> Unit = {},
) : EnginePlugin {
    override fun install(context: EngineContext) {
        installer(context)
    }
}
