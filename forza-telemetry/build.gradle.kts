plugins {
    alias(libs.plugins.kotlin.jvm)
    id("application")
}

application {
    mainClass.set("org.oncraft.forza.telemetry.ForzaTelemetryMainKt")
}

tasks.named<JavaExec>("run") {
    workingDir = rootDir
}

dependencies {
    // The mapper produces configs for the existing Jolt wheeled vehicle.
    implementation(project(":physics-jolt"))
    implementation(libs.jackson.databind)
    implementation(libs.jackson.module.kotlin)

    testImplementation(libs.kotlin.test)
    testImplementation(platform(libs.junit.bom))
    testImplementation(libs.junit.jupiter)
}
