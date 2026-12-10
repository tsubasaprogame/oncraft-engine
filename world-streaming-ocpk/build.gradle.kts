plugins {
    alias(libs.plugins.kotlin.jvm)
    id("application")
}

application {
    applicationName = "oncraft-world-streaming-ocpk"
    mainClass.set("org.oncraft.streaming.ocpk.demo.StreamingDemoMainKt")
}

tasks.named<JavaExec>("run") {
    workingDir = rootDir
}

dependencies {
    api(project(":world-streaming"))
    api(project(":asset-pipeline"))
    implementation(project(":core"))
    implementation(libs.jackson.databind)
    implementation(libs.jackson.module.kotlin)

    testImplementation(libs.kotlin.test)
    testImplementation(platform(libs.junit.bom))
    testImplementation(libs.junit.jupiter)
}
