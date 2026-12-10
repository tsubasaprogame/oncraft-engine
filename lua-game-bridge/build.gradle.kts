plugins {
    alias(libs.plugins.kotlin.jvm)
    id("application")
}

application {
    applicationName = "oncraft-lua-game-demo"
    mainClass.set("org.oncraft.script.game.demo.LuaGameDemoMainKt")
}

tasks.named<JavaExec>("run") {
    workingDir = rootDir
}

dependencies {
    api(project(":core"))
    api(project(":lua-scripting"))
    api(project(":net-mode"))
    api(project(":net-protocol"))

    testImplementation(libs.kotlin.test)
    testImplementation(platform(libs.junit.bom))
    testImplementation(libs.junit.jupiter)
}
