plugins {
    `java-library`
    kotlin("jvm")
}

dependencies {
    api(project(":reputation-model"))
    implementation(project(":event-model"))
    testImplementation(kotlin("test"))
}

java {
    toolchain { languageVersion.set(JavaLanguageVersion.of(17)) }
}
