plugins {
    alias(libs.plugins.kotlin.jvm)
}

dependencies {
    // Jackson только. :stat-model не зависит от :core, :entity-model.
    // Это осознанно: модуль должен быть переносимым в другой проект.
    api(libs.jackson.databind)
    implementation(libs.jackson.module.kotlin)

    testImplementation(libs.kotlin.test)
    testImplementation(platform(libs.junit.bom))
    testImplementation(libs.junit.jupiter)
}
