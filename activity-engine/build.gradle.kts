plugins {
    alias(libs.plugins.kotlin.jvm)
}

dependencies {
    api(project(":core"))
    api(project(":activity-model"))
    api(project(":player-model"))
    api(project(":event-model"))
    api(project(":event-engine"))
    api(project(":stat-model"))
    api(project(":stat-engine"))
    testImplementation(libs.kotlin.test)
    testImplementation(platform(libs.junit.bom))
    testImplementation(libs.junit.jupiter)
    testImplementation(libs.jackson.databind)
    testImplementation(libs.jackson.module.kotlin)
}
