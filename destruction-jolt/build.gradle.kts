plugins { alias(libs.plugins.kotlin.jvm) }

dependencies {
    api(project(":destruction-core"))
    api(project(":physics-jolt"))

    testImplementation(libs.kotlin.test)
    testImplementation(platform(libs.junit.bom))
    testImplementation(libs.junit.jupiter)
}
