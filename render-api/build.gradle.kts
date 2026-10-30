plugins {
    alias(libs.plugins.kotlin.jvm)
}

dependencies {
    api(libs.jackson.databind)
    api(libs.jackson.module.kotlin)

    testImplementation(libs.kotlin.test)
    testImplementation(platform(libs.junit.bom))
    testImplementation(libs.junit.jupiter)
}
