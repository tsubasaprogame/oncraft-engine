plugins {
    alias(libs.plugins.kotlin.jvm)
}

dependencies {
    api(project(":core"))
    api(project(":galaxy-model"))
    api(project(":mission-model"))
    api(project(":blueprint-model"))
    api(project(":dialogue-model"))
    api(project(":faction-model"))

    testImplementation(libs.kotlin.test)
    testImplementation(platform(libs.junit.bom))
    testImplementation(libs.junit.jupiter)
}
