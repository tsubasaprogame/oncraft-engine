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
    api(project(":app"))  // ← ВРЕМЕННО, SystemSpawner, ModuleWeaponResolver, PlayerDialogueActionApplier, SystemSession
    api(project(":world-engine"))
    api(project(":session-api"))
    api(project(":player-engine"))
    api(project(":dialogue-engine"))
    implementation(libs.kotlin.coroutines.core)
    testImplementation(libs.kotlin.test)
    testImplementation(platform(libs.junit.bom))
    testImplementation(libs.junit.jupiter)
}
