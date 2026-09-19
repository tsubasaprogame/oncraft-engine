plugins {
    `java-library`
    kotlin("jvm")
}

dependencies {
    api(project(":world-model"))
    implementation(project(":galaxy-model"))
    implementation(project(":system-state"))
    testImplementation(kotlin("test"))
}

java {
    toolchain { languageVersion.set(JavaLanguageVersion.of(17)) }
}
