plugins { alias(libs.plugins.kotlin.jvm) }

dependencies {
    api(project(":core"))
    api(project(":player-model"))
    api(project(":reputation"))
    implementation(libs.kotlin.coroutines.core)
    implementation(project(":event"))

    testImplementation(libs.kotlin.test)
    testImplementation(platform(libs.junit.bom))
    testImplementation(libs.junit.jupiter)
}
