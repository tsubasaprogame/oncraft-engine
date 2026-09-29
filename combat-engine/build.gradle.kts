plugins {
    alias(libs.plugins.kotlin.jvm)
}

dependencies {
    api(project(":core"))
    api(project(":combat-model"))
    api(project(":system-state"))
    api(project(":flight-engine"))
    api(project(":space-model"))
    api(project(":event-model"))
    testImplementation(libs.kotlin.test)
    testImplementation(platform(libs.junit.bom))
    testImplementation(libs.junit.jupiter)
}