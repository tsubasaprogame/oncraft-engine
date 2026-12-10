plugins {
    alias(libs.plugins.kotlin.jvm)
}

dependencies {
    // :social-model симметричен :stat — content-agnostic.
    // StatId нужен, чтобы ссылаться на параметры (:stat).
    api(project(":stat"))

    implementation(libs.jackson.module.kotlin)

    testImplementation(libs.kotlin.test)
    testImplementation(platform(libs.junit.bom))
    testImplementation(libs.junit.jupiter)
}
