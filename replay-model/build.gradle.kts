plugins { id("oncraft.jackson-library") }

dependencies {
    // Replay contracts stay independent of :slices-* and UI.
    api(project(":core"))
    // Capture/restore uses the runtime system and player contracts.
    api(project(":system-state"))
    api(project(":player-model"))
    implementation(libs.slf4j.api)
}
