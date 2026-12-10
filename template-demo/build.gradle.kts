plugins {
    alias(libs.plugins.kotlin.jvm)
    id("application")
}

application {
    applicationName = "oncraft-template-demo"
    mainClass.set("org.oncraft.template.TemplateMainKt")
}

tasks.named<JavaExec>("run") {
    workingDir = rootDir
    // Start-OnCraftNative.ps1 passes the render port the same way the other demos do.
    listOf(
        "oncraft.render.port",
        "oncraft.template.db",
        "oncraft.template.saveEvery",
        "oncraft.template.load",
    ).forEach { name ->
        System.getProperty(name)?.let { systemProperty(name, it) }
    }
}

dependencies {
    implementation(project(":core"))
    implementation(project(":ecs-core"))
    implementation(project(":ecs-save"))
    implementation(project(":pocket-worlds"))
    // WorldDatabase is the storage handle PocketWorldRepository accepts.
    implementation(project(":world-db"))
    implementation(project(":procgen"))
    implementation(project(":render-api"))
    // RenderTcpServer is the existing single-client loopback render transport.
    implementation(project(":render-bridge"))

    testImplementation(libs.kotlin.test)
    testImplementation(platform(libs.junit.bom))
    testImplementation(libs.junit.jupiter)
}
