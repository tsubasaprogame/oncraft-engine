plugins {
    id("oncraft.jackson-library")
}

/**
 * Consolidated event module: event types/factories (`org.oncraft.event.model`)
 * plus the synchronous in-memory bus/store implementations
 * (`org.oncraft.event.engine`).
 *
 * The model already exposed `EventBus`/`EventStore` contracts; the old
 * `:event-engine` split only added a second always-together module, so both
 * source sets now live here. Kotlin packages are unchanged.
 */
dependencies {
    api(project(":core"))
    api(project(":item-model"))
}
