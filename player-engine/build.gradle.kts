plugins { alias(libs.plugins.kotlin.jvm) }

dependencies {
    api(project(":core"))
    api(project(":player-model"))
    api(project(":reputation-model"))
    implementation(libs.kotlin.coroutines.core)
    implementation(project(":event-model"))

    testImplementation(libs.kotlin.test)
    testImplementation(platform(libs.junit.bom))
    testImplementation(libs.junit.jupiter)
}
