plugins {
    `java-library`
    kotlin("jvm")
}

dependencies {
    api(project(":world-model"))
    // NpcEconomy принимает Market в публичной сигнатуре — тип должен быть
    // виден и вызывающим модулям, не только внутри world-engine.
    api(project(":market-model"))
    implementation(project(":galaxy-model"))
    implementation(project(":system-state"))
    implementation(project(":space-model"))
    testImplementation(kotlin("test"))
}

java {
    toolchain { languageVersion.set(JavaLanguageVersion.of(17)) }
}
