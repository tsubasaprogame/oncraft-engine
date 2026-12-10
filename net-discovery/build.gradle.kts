plugins {
    id("oncraft.jackson-library")
    application
}

application {
    applicationName = "oncraft-net-discovery"
    mainClass.set("org.oncraft.net.discovery.DiscoveryMainKt")
}

tasks.named<JavaExec>("run") {
    workingDir = rootDir
}

dependencies {
    api(project(":core"))
    api(project(":net-protocol"))
}
