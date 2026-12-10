plugins {
    id("oncraft.kotlin-library")
}

/**
 * Consolidated reputation module: thresholds/rules (`org.oncraft.reputation.model`)
 * and rule evaluation/decay (`org.oncraft.reputation.engine`).
 *
 * Both packages already shared `:core` and `:event`; the engine added no
 * dependency of its own. Kotlin packages are unchanged.
 */
dependencies {
    api(project(":core"))
    api(project(":event"))
}
