plugins {
    alias(libs.plugins.kotlin.jvm)
}

dependencies {
    api(project(":core"))
    api(project(":blueprint-model"))
    api(project(":template-model"))
    api(project(":ship-model"))
    api(project(":character-model"))
    api(project(":item-model"))
    api(project(":inventory-model"))
    testImplementation(libs.kotlin.test)
    testImplementation(platform(libs.junit.bom))
    testImplementation(libs.junit.jupiter)
    testImplementation(libs.jackson.databind)
    testImplementation(libs.jackson.module.kotlin)
}
