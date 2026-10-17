plugins {
    alias(libs.plugins.kotlin.jvm)
}

dependencies {
    api(project(":social-model"))
    api(project(":event-model"))
    api(project(":stat-engine"))

    implementation(libs.jackson.databind)
    implementation(libs.jackson.module.kotlin)

    testImplementation(project(":event-engine"))
    testImplementation(libs.kotlin.test)
    testImplementation(platform(libs.junit.bom))
    testImplementation(libs.junit.jupiter)
}
