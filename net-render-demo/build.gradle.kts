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
 *
 * Prediction is opt-in and additive: the launcher only sets the `netRenderPrediction*`
 * / `netRenderInterpolation*` properties when the user passes the matching switches,
 * so an unflagged launch stays on the unchanged default path.
 *
 * The discovery / TLS / auth properties (`netRenderAnnounce`, `netRenderRoomName`,
 * `netRenderTls*`, `netRenderAuthToken`) are read the same way whether the launcher
 * supplies them via `-P` or via `ORG_GRADLE_PROJECT_*` environment variables; the
 * launcher prefers environment variables for value-bearing options so paths and
 * passwords with spaces survive the cmd argument chain.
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
    val prediction = providers.gradleProperty("netRenderPrediction").orElse("false")
    val predictionDelayTicks = providers.gradleProperty("netRenderPredictionDelayTicks")
    val interpolationDelayTicks = providers.gradleProperty("netRenderInterpolationDelayTicks")
    val announce = providers.gradleProperty("netRenderAnnounce").orElse("false")
    val roomName = providers.gradleProperty("netRenderRoomName")
    val tls = providers.gradleProperty("netRenderTls").orElse("false")
    val tlsKeystore = providers.gradleProperty("netRenderTlsKeystore")
    val tlsPassword = providers.gradleProperty("netRenderTlsPassword")
    val tlsTruststore = providers.gradleProperty("netRenderTlsTruststore")
    val tlsTrustPassword = providers.gradleProperty("netRenderTlsTrustPassword")
    val tlsClientAuth = providers.gradleProperty("netRenderTlsClientAuth").orElse("false")
    val tlsServerName = providers.gradleProperty("netRenderTlsServerName")
    val authToken = providers.gradleProperty("netRenderAuthToken")

    val launchArgs = mutableListOf("--solo", "--bots", "1", "--render-port", renderPort.get())
    if (netInput.get().toBoolean()) {
        launchArgs += "--net-input"
    }
    if (smoke.get().toBoolean()) {
        launchArgs += "--smoke"
        ticks.orNull?.let { launchArgs += listOf("--ticks", it) }
    }
    // Any prediction property enables the engine; the CLI also implies prediction from
    // --interpolation-delay-ticks alone, so mirror that here.
    if (prediction.get().toBoolean() ||
        predictionDelayTicks.isPresent ||
        interpolationDelayTicks.isPresent
    ) {
        launchArgs += "--prediction"
    }
    predictionDelayTicks.orNull?.let { launchArgs += listOf("--prediction-delay-ticks", it) }
    interpolationDelayTicks.orNull?.let { launchArgs += listOf("--interpolation-delay-ticks", it) }
    // Discovery: --announce broadcasts the LAN room every two seconds;
    // --room-name only makes sense alongside it (the CLI requires --announce).
    if (announce.get().toBoolean()) {
        launchArgs += "--announce"
        roomName.orNull?.let { launchArgs += listOf("--room-name", it) }
    }
    // TLS: a host/solo --tls requires --tls-keystore and --tls-password (the CLI
    // validates this). Truststore/trust-password/client-auth/server-name are
    // optional overrides; the demo never prints the password values.
    if (tls.get().toBoolean()) {
        launchArgs += "--tls"
        tlsKeystore.orNull?.let { launchArgs += listOf("--tls-keystore", it) }
        tlsPassword.orNull?.let { launchArgs += listOf("--tls-password", it) }
        tlsTruststore.orNull?.let { launchArgs += listOf("--tls-truststore", it) }
        tlsTrustPassword.orNull?.let { launchArgs += listOf("--tls-trust-password", it) }
        if (tlsClientAuth.get().toBoolean()) {
            launchArgs += "--tls-client-auth"
        }
        tlsServerName.orNull?.let { launchArgs += listOf("--tls-server-name", it) }
    }
    // Auth token works with or without TLS.
    authToken.orNull?.let { launchArgs += listOf("--auth-token", it) }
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
