plugins {
    alias(libs.plugins.kotlin.jvm)
}

dependencies {
    api(project(":stat-model"))

    testImplementation(libs.kotlin.test)
    testImplementation(platform(libs.junit.bom))
    testImplementation(libs.junit.jupiter)
}
