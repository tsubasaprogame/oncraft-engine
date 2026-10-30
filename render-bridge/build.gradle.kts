plugins {
    alias(libs.plugins.kotlin.jvm)
}

dependencies {
    api(project(":render-api"))
    api(project(":slices-root"))
    implementation(libs.kotlin.coroutines.core)
    testImplementation(libs.kotlin.test)
    testImplementation(platform(libs.junit.bom))
    testImplementation(libs.junit.jupiter)
}
