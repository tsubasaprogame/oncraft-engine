plugins {
    id("oncraft.jackson-library")
}

/**
 * Consolidated stat module: content-agnostic stat/resource schemas
 * (`org.oncraft.stat.model`) and d20 resolution (`org.oncraft.stat.engine`).
 *
 * The engine only depends on the model, so merging adds no third-party or
 * project dependency. Kotlin packages are unchanged.
 */
