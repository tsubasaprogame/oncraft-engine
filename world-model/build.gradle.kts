plugins {
    `java-library`
    kotlin("jvm")
}

dependencies {
    api(project(":core"))
    api(project(":system-state"))
    api(project(":grid-model"))
    api(project(":galaxy-model"))
    testImplementation(kotlin("test"))
}

java {
    toolchain { languageVersion.set(JavaLanguageVersion.of(17)) }
}
