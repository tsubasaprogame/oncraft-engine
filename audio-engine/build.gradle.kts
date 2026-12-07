plugins {
    alias(libs.plugins.kotlin.jvm)
}
dependencies {
    implementation(project(":core"))

    testImplementation(libs.kotlin.test)
    testImplementation(platform(libs.junit.bom))
    testImplementation(libs.junit.jupiter)
}
java {
    toolchain { languageVersion.set(JavaLanguageVersion.of(17)) }
}
