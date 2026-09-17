plugins { alias(libs.plugins.kotlin.jvm) }

dependencies {
    api(project(":core"))
    api(project(":player-model"))
    implementation(libs.kotlin.coroutines.core)

    testImplementation(libs.kotlin.test)
    testImplementation(platform(libs.junit.bom))
    testImplementation(libs.junit.jupiter)
}
