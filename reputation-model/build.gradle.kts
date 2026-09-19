plugins {
    `java-library`
    kotlin("jvm")
}

dependencies {
    api(project(":core"))
    api(project(":event-model"))
    testImplementation(kotlin("test"))
}

java {
    toolchain { languageVersion.set(JavaLanguageVersion.of(17)) }
}
