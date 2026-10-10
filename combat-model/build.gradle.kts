plugins {
    alias(libs.plugins.kotlin.jvm)
}

dependencies {
    api(project(":core"))
    api(project(":entity-model"))
    api(project(":system-state"))
    api(project(":space-model"))
    api(project(":tick-model"))
    api(project(":world-model"))
    api(project(":world-engine"))
    api(libs.jackson.databind)
    implementation(libs.jackson.module.kotlin)
    testImplementation(libs.kotlin.test)
    testImplementation(platform(libs.junit.bom))
    testImplementation(libs.junit.jupiter)
    testImplementation(project(":ship-model"))
    testImplementation(project(":faction-model"))
}
