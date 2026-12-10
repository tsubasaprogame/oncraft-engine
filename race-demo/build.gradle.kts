plugins {
    alias(libs.plugins.kotlin.jvm)
    id("application")
}

application {
    mainClass.set("org.oncraft.race.demo.RaceDemoMainKt")
}

tasks.named<JavaExec>("run") {
    workingDir = rootDir
    listOf(
        "oncraft.render.port",
        "oncraft.race.preset",
        "oncraft.race.skinned",
        "oncraft.race.bots",
    ).forEach { name ->
        System.getProperty(name)?.let { systemProperty(name, it) }
    }
}

dependencies {
    // RenderTcpServer is the existing single-client loopback transport.
    implementation(project(":render-bridge"))
    implementation(project(":physics-jolt"))
    // Pure tick-driven race rules and the deterministic waypoint driver.
    implementation(project(":race-rules"))
    // Deterministic CPU sampling for the opt-in skinned bar.
    implementation(project(":animation-core"))
    // Optional telemetry-derived vehicle presets for the demo.
    implementation(project(":forza-telemetry"))
    testImplementation(libs.kotlin.test)
    testImplementation(platform(libs.junit.bom))
    testImplementation(libs.junit.jupiter)
}
