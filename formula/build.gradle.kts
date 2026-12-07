plugins { alias(libs.plugins.kotlin.jvm) }

dependencies {
    api(project(":core"))

    testImplementation(platform(libs.junit.bom))
    testImplementation(libs.junit.jupiter)
}
