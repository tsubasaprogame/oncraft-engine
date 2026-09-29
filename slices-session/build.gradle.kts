plugins {
    alias(libs.plugins.kotlin.jvm)
}

dependencies {
    api(project(":core"))
    api(project(":slices-core"))
    api(project(":slices-content"))
    api(project(":slices-registry"))
    api(project(":slices-domain"))
    api(project(":slices-player"))
    api(project(":app"))  // ← ВРЕМЕННО, PlayerEngine, SettingsStore
    api(project(":world-engine"))
    api(project(":world-model"))
    api(project(":session-api"))
    api(project(":player-engine"))
    api(project(":dialogue-engine"))
    api(project(":combat-engine"))
    api(project(":combat-model"))
    api(project(":flight-engine"))
    api(project(":ship-model"))
    api(project(":space-model"))
    api(project(":system-state"))
    api(project(":tick-model"))
    api(project(":blueprint-engine"))
    api(project(":blueprint-model"))
    implementation(libs.kotlin.coroutines.core)
    testImplementation(libs.kotlin.test)
    testImplementation(platform(libs.junit.bom))
    testImplementation(libs.junit.jupiter)
}
