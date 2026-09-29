plugins {
    alias(libs.plugins.kotlin.jvm)
    application
}

dependencies {
    api(project(":slices-root"))
    api(project(":slices-content"))
    api(project(":session-api"))
    implementation(project(":core"))
    implementation(project(":space-model"))
    implementation(project(":system-state"))
    implementation(project(":tick-model"))
    implementation(project(":flight-engine"))
    implementation(project(":ship-model"))
    implementation(project(":quest-model"))
    implementation(project(":formula"))
    implementation(project(":parser-qm"))
    implementation(project(":parser-qmm"))
    implementation(project(":engine"))
    implementation(project(":ui-cli"))
    implementation(project(":galaxy-engine"))
    implementation(project(":player-model"))
    implementation(project(":player-engine"))
    implementation(project(":multiplayer-engine"))
    implementation(project(":save-model"))
    implementation(project(":template-model"))
    implementation(project(":event-engine"))
    implementation(project(":blueprint-model"))
    implementation(project(":blueprint-engine"))
    implementation(project(":mission-model"))
    implementation(project(":mission-engine"))
    implementation(project(":dialogue-model"))
    implementation(project(":dialogue-engine"))
    implementation(project(":world-engine"))
    implementation(project(":reputation-engine"))
    implementation(project(":faction-model"))
    implementation(project(":content-validator"))
    implementation(project(":audio-engine"))
    implementation(project(":combat-engine"))
    implementation(libs.kotlin.coroutines.core)
    implementation(libs.jackson.module.kotlin)
    implementation(libs.jackson.databind)
    implementation(libs.slf4j.api)
    implementation(libs.slf4j.simple)

    testImplementation(libs.kotlin.test)
    testImplementation(platform(libs.junit.bom))
    testImplementation(libs.junit.jupiter)
}

application {
    mainClass.set("org.oncraft.app.MainKt")
    applicationDefaultJvmArgs = listOf(
        "-Dfile.encoding=UTF-8",
        "-Dstdout.encoding=UTF-8",
        "-Dstderr.encoding=UTF-8",
        "-Dsun.stdout.encoding=UTF-8",
        "-Dsun.stderr.encoding=UTF-8",
        "-Doncraft.galaxy.dir=${projectDir}/src/main/resources/galaxy",
        "-Doncraft.systems.dir=${projectDir}/../content/systems"
    )
}

tasks.named<org.gradle.api.tasks.application.CreateStartScripts>("startScripts") {
    doLast {
        val batFile = windowsScript
        val content = batFile.readText()
        if (!content.contains("chcp 65001")) {
            batFile.writeText("@echo off\nchcp 65001 > nul\n" + content.removePrefix("@echo off\n"))
        }
    }
}
