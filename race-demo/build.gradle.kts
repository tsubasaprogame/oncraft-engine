plugins {
    alias(libs.plugins.kotlin.jvm)
    id("application")
}

application {
    mainClass.set("org.oncraft.race.demo.RaceDemoMainKt")
}

tasks.named<JavaExec>("run") {
    workingDir = rootDir
    listOf("oncraft.render.port", "oncraft.race.preset").forEach { name ->
        System.getProperty(name)?.let { systemProperty(name, it) }
    }
}

dependencies {
    // RenderTcpServer is the existing single-client loopback transport.
    implementation(project(":render-bridge"))
    implementation(project(":physics-jolt"))
    // Optional telemetry-derived vehicle presets for the demo.
    implementation(project(":forza-telemetry"))
    testImplementation(libs.kotlin.test)
    testImplementation(platform(libs.junit.bom))
    testImplementation(libs.junit.jupiter)
}
