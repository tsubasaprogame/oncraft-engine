plugins {
    alias(libs.plugins.kotlin.jvm)
}

dependencies {
    api(project(":market-model"))
    api(project(":player-model"))
    api(project(":item-model"))
    api(project(":inventory-model"))
    api(project(":core"))
    testImplementation(libs.kotlin.test)
    testImplementation(platform(libs.junit.bom))
    testImplementation(libs.junit.jupiter)
}