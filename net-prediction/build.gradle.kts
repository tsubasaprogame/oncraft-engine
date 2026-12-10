plugins {
    alias(libs.plugins.kotlin.jvm)
    id("application")
}

application {
    applicationName = "oncraft-net-prediction-demo"
    mainClass.set("org.oncraft.net.prediction.demo.PredictionSimulationDemoKt")
}

tasks.named<JavaExec>("run") {
    workingDir = rootDir
}

dependencies {
    implementation(project(":net-mode"))
    implementation(project(":net-protocol"))
    implementation(project(":core"))

    testImplementation(libs.kotlin.test)
    testImplementation(platform(libs.junit.bom))
    testImplementation(libs.junit.jupiter)
}
