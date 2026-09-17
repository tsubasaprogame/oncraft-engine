plugins { alias(libs.plugins.kotlin.jvm) }

dependencies {
    api(project(":core"))
    api(project(":quest-model"))
    api(project(":formula"))
    implementation(project(":parser-qm"))
    implementation(project(":parser-qmm"))
    implementation(libs.kotlin.coroutines.core)
    implementation(libs.slf4j.api)
    implementation(project(":event-model"))

    testImplementation(libs.kotlin.test)
    testImplementation(platform(libs.junit.bom))
    testImplementation(libs.junit.jupiter)
}
