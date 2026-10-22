plugins {
    alias(libs.plugins.kotlin.jvm)
}

dependencies {
    // Только модель: ни :slices-*, ни UI. Лог команд должен читаться
    // и писаться кем угодно, включая будущий сетевой слой.
    api(project(":core"))
    api(libs.jackson.databind)
    implementation(libs.jackson.module.kotlin)
    testImplementation(libs.kotlin.test)
    testImplementation(platform(libs.junit.bom))
    testImplementation(libs.junit.jupiter)
}
