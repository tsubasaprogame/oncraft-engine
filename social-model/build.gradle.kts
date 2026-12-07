plugins {
    alias(libs.plugins.kotlin.jvm)
}

dependencies {
    // :social-model симметричен :stat-model — content-agnostic.
    // StatId нужен, чтобы ссылаться на параметры (:stat-model).
    api(project(":stat-model"))

    implementation(libs.jackson.module.kotlin)

    testImplementation(libs.kotlin.test)
    testImplementation(platform(libs.junit.bom))
    testImplementation(libs.junit.jupiter)
}
