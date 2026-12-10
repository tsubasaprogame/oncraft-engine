plugins { id("oncraft.jackson-library") }

/**
 * Device-agnostic, deterministic input action mapping.
 *
 * Native windowing and UI layers convert platform events into
 * `org.oncraft.input.InputFrame` snapshots and call
 * `org.oncraft.input.InputActions.update`. This module owns no polling loop,
 * clock, native handle or UI dependency.
 *
 * Jackson is used only for the versioned `config/input-map.json` format and
 * user input profiles; the tick resolver itself stays pure Kotlin.
 */
dependencies {
    api(project(":core"))
}
