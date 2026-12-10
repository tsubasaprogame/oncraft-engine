plugins {
    alias(libs.plugins.kotlin.jvm)
}

/**
 * Device-agnostic, deterministic input action mapping.
 *
 * Native windowing and UI layers will convert their platform events into
 * [org.oncraft.input.InputFrame] snapshots and call [org.oncraft.input.InputActions.update].
 * This module owns no polling loop, clock, native handle or UI dependency.
 */
dependencies {
    api(project(":core"))

    testImplementation(libs.kotlin.test)
    testImplementation(platform(libs.junit.bom))
    testImplementation(libs.junit.jupiter)
}
