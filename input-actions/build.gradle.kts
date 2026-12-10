plugins { id("oncraft.kotlin-library") }

/**
 * Device-agnostic, deterministic input action mapping.
 *
 * Native windowing and UI layers convert platform events into
 * `org.oncraft.input.InputFrame` snapshots and call
 * `org.oncraft.input.InputActions.update`. This module owns no polling loop,
 * clock, native handle or UI dependency.
 */
dependencies {
    api(project(":core"))
}
