plugins {
    alias(libs.plugins.kotlin.jvm)
    id("application")
}

application {
    applicationName = "oncraft-pocket-worlds"
    mainClass.set("org.oncraft.world.pocket.PocketWorldsMainKt")
}

tasks.named<JavaExec>("run") {
    workingDir = rootDir
}

dependencies {
    implementation(project(":world-db"))
    implementation(project(":ecs-save"))
    implementation(project(":ecs-core"))
    implementation(project(":core"))
    implementation(libs.jackson.databind)

    testImplementation(project(":mode-runtime"))
    testImplementation(project(":event"))
    testImplementation(project(":net-mode"))
    testImplementation(project(":net-protocol"))
    testImplementation(libs.kotlin.test)
    testImplementation(platform(libs.junit.bom))
    testImplementation(libs.junit.jupiter)
}
