plugins {
    alias(libs.plugins.kotlin.jvm)
    id("application")
}

application {
    applicationName = "oncraft-net-demo"
    mainClass.set("org.oncraft.net.mode.demo.NetDemoMainKt")
}

tasks.named<JavaExec>("run") {
    workingDir = rootDir
}

dependencies {
    implementation(project(":net-protocol"))
    implementation(project(":core"))
    implementation(project(":ui-control"))
    implementation(libs.jackson.databind)
    implementation(libs.jackson.module.kotlin)

    testImplementation(libs.kotlin.test)
    testImplementation(platform(libs.junit.bom))
    testImplementation(libs.junit.jupiter)
    testImplementation(project(":mode-runtime"))
    testImplementation(project(":save-model"))
    testImplementation(project(":ecs-save"))
}
