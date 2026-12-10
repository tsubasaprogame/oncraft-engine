plugins { alias(libs.plugins.kotlin.jvm) }

dependencies {
    implementation(project(":core"))
    implementation(libs.sqlite.jdbc)

    testImplementation(libs.kotlin.test)
    testImplementation(platform(libs.junit.bom))
    testImplementation(libs.junit.jupiter)
}
