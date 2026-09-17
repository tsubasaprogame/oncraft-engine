plugins { alias(libs.plugins.kotlin.jvm) }

dependencies {
    api(project(":core"))
    api(project(":galaxy-model"))

    implementation(libs.kotlin.coroutines.core)
    implementation(project(":event-model"))

    testImplementation(libs.kotlin.test)
    testImplementation(platform(libs.junit.bom))
    testImplementation(libs.junit.jupiter)
}
