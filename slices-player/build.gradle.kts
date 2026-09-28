plugins {
    alias(libs.plugins.kotlin.jvm)
}

dependencies {
    api(project(":core"))
    api(project(":slices-core"))
    api(project(":slices-content"))
    api(project(":slices-registry"))
    api(project(":slices-domain"))
    api(project(":app"))  // ← ВРЕМЕННО, PlayerEngine, SettingsStore, PlayerDialogueActionApplier
    api(project(":player-engine"))
    api(project(":player-model"))
    testImplementation(libs.kotlin.test)
    testImplementation(platform(libs.junit.bom))
    testImplementation(libs.junit.jupiter)
}
