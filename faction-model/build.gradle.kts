plugins {
    `java-library`
    kotlin("jvm")
}

dependencies {
    api(project(":core"))
    api(libs.jackson.databind)
    implementation(libs.jackson.module.kotlin)

    testImplementation(kotlin("test"))
}

java {
    toolchain { languageVersion.set(JavaLanguageVersion.of(17)) }
}
