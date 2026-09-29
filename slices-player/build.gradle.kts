plugins {
    alias(libs.plugins.kotlin.jvm)
}

dependencies {
    api(project(":core"))
    api(project(":slices-core"))
    api(project(":slices-content"))
    api(project(":slices-registry"))
    api(project(":slices-domain"))
    api(project(":app"))  // ← ВРЕМЕННО, PlayerEngine, SettingsStore
    api(project(":player-engine"))
    api(project(":player-model"))
    api(project(":mission-engine"))
    api(project(":dialogue-engine"))
    api(project(":combat-model"))
    testImplementation(libs.kotlin.test)
    testImplementation(platform(libs.junit.bom))
    testImplementation(libs.junit.jupiter)
}
