plugins {
    id("oncraft.kotlin-library")
    application
}

application {
    mainClass.set("org.oncraft.ironyard.demo.IronYardDemoMainKt")
}

tasks.named<JavaExec>("run") {
    workingDir = rootDir
    System.getProperty("oncraft.render.port")?.let {
        systemProperty("oncraft.render.port", it)
    }
}

dependencies {
    implementation(project(":render-bridge"))
}
