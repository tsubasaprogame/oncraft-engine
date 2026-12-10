plugins {
    alias(libs.plugins.kotlin.jvm)
    id("application")
}

application {
    mainClass.set("org.oncraft.destruction.demo.DestructionDemoMainKt")
}

tasks.named<JavaExec>("run") {
    workingDir = rootDir
    listOf("oncraft.render.port").forEach { name ->
        System.getProperty(name)?.let { systemProperty(name, it) }
    }
}

dependencies {
    // RenderTcpServer is the existing single-client loopback transport.
    implementation(project(":render-bridge"))
    // BreakableAssembly plus the deterministic damage core it exposes.
    implementation(project(":destruction-jolt"))

    testImplementation(libs.kotlin.test)
    testImplementation(platform(libs.junit.bom))
    testImplementation(libs.junit.jupiter)
}
