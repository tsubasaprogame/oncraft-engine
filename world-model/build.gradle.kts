plugins {
    `java-library`
    kotlin("jvm")
}

dependencies {
    api(project(":core"))
    api(project(":system-state"))
    api(project(":space-model"))
    api(project(":galaxy-model"))
    api(project(":faction-model"))
    implementation("com.fasterxml.jackson.module:jackson-module-kotlin")
    testImplementation(kotlin("test"))
}

java {
    toolchain { languageVersion.set(JavaLanguageVersion.of(17)) }
}
