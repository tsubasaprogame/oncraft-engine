plugins {
    id("oncraft.kotlin-library")
    application
}

application {
    mainClass.set("org.oncraft.rpg.demo.RpgDemoMainKt")
}

tasks.named<JavaExec>("run") {
    workingDir = rootDir
    System.getProperty("oncraft.render.port")?.let {
        systemProperty("oncraft.render.port", it)
    }
}

dependencies {
    // RenderTcpServer is the existing single-client loopback transport.
    implementation(project(":render-bridge"))
    implementation(project(":physics-jolt"))
}
