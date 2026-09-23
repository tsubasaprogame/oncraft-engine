plugins {
    `java-library`
    kotlin("jvm")
}

dependencies {
    api(project(":core"))
    api(project(":system-state"))
    api(project(":space-model"))
    api(project(":galaxy-model"))
    testImplementation(kotlin("test"))
}

java {
    toolchain { languageVersion.set(JavaLanguageVersion.of(17)) }
}
