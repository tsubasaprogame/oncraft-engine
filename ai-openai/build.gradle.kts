plugins { alias(libs.plugins.kotlin.jvm) }

dependencies {
    api(project(":ai-core"))
    implementation(libs.kotlin.coroutines.core)

    testImplementation(libs.kotlin.test)
    testImplementation(platform(libs.junit.bom))
    testImplementation(libs.junit.jupiter)
    testImplementation(libs.kotlin.coroutines.core)
}
