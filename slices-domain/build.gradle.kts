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
    api(project(":reputation-engine"))
    api(project(":item-model"))
    api(project(":blueprint-engine"))
    api(project(":faction-model"))
    api(project(":engine"))
    api(project(":quest-model"))
    testImplementation(libs.kotlin.test)
    testImplementation(platform(libs.junit.bom))
    testImplementation(libs.junit.jupiter)
}
