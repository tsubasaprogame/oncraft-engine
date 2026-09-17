plugins { alias(libs.plugins.kotlin.jvm) }

dependencies {
    api(project(":core"))
    api(project(":quest-model"))
    api(libs.jackson.databind)
    implementation(libs.jackson.module.kotlin)

    testImplementation(libs.kotlin.test)
    testImplementation(platform(libs.junit.bom))
    testImplementation(libs.junit.jupiter)
    testImplementation(libs.kotlin.coroutines.core)
}
