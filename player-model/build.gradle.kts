plugins { alias(libs.plugins.kotlin.jvm) }

dependencies {
    api(project(":core"))
    api(project(":inventory-model"))
    api(project(":ship-model"))
    api(project(":mission-model"))
    api(project(":activity-model"))
    api(libs.jackson.databind)
    implementation(libs.jackson.module.kotlin)

    testImplementation(libs.kotlin.test)
    testImplementation(platform(libs.junit.bom))
    testImplementation(libs.junit.jupiter)
}
