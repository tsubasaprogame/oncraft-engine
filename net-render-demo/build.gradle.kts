plugins {
    alias(libs.plugins.kotlin.jvm)
    id("application")
}

application {
    applicationName = "oncraft-net-render-demo"
    mainClass.set("org.oncraft.net.render.NetRenderMainKt")
}

tasks.named<JavaExec>("run") {
    workingDir = rootDir
}

/**
 * Launcher entry point used by scripts/Start-OnCraftNative.ps1 -NetRender.
 *
 * A dedicated task keeps the render port a single `-P` property and avoids
 * shell quoting around `--args="..."` when the host starts hidden through cmd.
 */
tasks.register<JavaExec>("runSolo") {
    group = "application"
    description = "Run the network render demo in solo mode (host + client + render server)."
    mainClass.set("org.oncraft.net.render.NetRenderMainKt")
    classpath = sourceSets["main"].runtimeClasspath
    workingDir = rootDir

    val renderPort = providers.gradleProperty("netRenderPort").orElse("0")
    val smoke = providers.gradleProperty("netRenderSmoke").orElse("false")
    val ticks = providers.gradleProperty("netRenderTicks")
    val netInput = providers.gradleProperty("netRenderInput").orElse("true")

    val launchArgs = mutableListOf("--solo", "--bots", "1", "--render-port", renderPort.get())
    if (netInput.get().toBoolean()) {
        launchArgs += "--net-input"
    }
    if (smoke.get().toBoolean()) {
        launchArgs += "--smoke"
        ticks.orNull?.let { launchArgs += listOf("--ticks", it) }
    }
    args(launchArgs)
}

dependencies {
    implementation(project(":net-mode"))
    implementation(project(":net-discovery"))
    implementation(project(":net-tls"))
    implementation(project(":net-prediction"))
    implementation(project(":net-protocol"))
    implementation(project(":render-api"))
    // RenderTcpServer is the existing single-client loopback render transport.
    implementation(project(":render-bridge"))
    implementation(project(":core"))
    implementation(libs.jackson.databind)

    testImplementation(libs.kotlin.test)
    testImplementation(platform(libs.junit.bom))
    testImplementation(libs.junit.jupiter)
}
