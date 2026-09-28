plugins {
    alias(libs.plugins.kotlin.jvm)
}

dependencies {
    api(project(":core"))
    api(project(":slices-core"))
    api(project(":slices-content"))
    api(project(":slices-registry"))
    api(project(":app"))  // ← ВРЕМЕННО
    api(project(":combat-engine"))
    api(project(":mission-engine"))
    api(project(":dialogue-engine"))
    api(project(":galaxy-engine"))
    api(project(":multiplayer-engine"))
    testImplementation(libs.kotlin.test)
    testImplementation(platform(libs.junit.bom))
    testImplementation(libs.junit.jupiter)
}
