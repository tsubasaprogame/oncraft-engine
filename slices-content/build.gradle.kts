plugins {
    alias(libs.plugins.kotlin.jvm)
}

dependencies {
    api(project(":core"))
    api(project(":slices-core"))
    api(project(":template-model"))
    api(project(":faction-model"))
    api(project(":blueprint-model"))
    api(project(":blueprint-engine"))
    api(project(":app"))  // ← ВРЕМЕННО, FileXxxSource из :app
    implementation(libs.jackson.databind)
    implementation(libs.jackson.module.kotlin)
    testImplementation(libs.kotlin.test)
    testImplementation(platform(libs.junit.bom))
    testImplementation(libs.junit.jupiter)
}
