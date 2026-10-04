plugins {
    alias(libs.plugins.kotlin.jvm)
}

dependencies {
    api(project(":core"))
    api(project(":slices-core"))
    api(project(":slices-content"))
    api(project(":market-model"))
    api(project(":template-model"))
    api(project(":faction-model"))
    api(project(":blueprint-model"))
    api(project(":blueprint-engine"))
    api(project(":combat-model"))
    api(project(":mission-engine"))
    api(project(":dialogue-engine"))
    api(project(":content-validator"))
    api(project(":galaxy-model"))
    implementation(libs.kotlin.coroutines.core)
    testImplementation(libs.kotlin.test)
    testImplementation(platform(libs.junit.bom))
    testImplementation(libs.junit.jupiter)
}
