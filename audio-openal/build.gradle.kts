plugins {
    alias(libs.plugins.kotlin.jvm)
}

dependencies {
    api(project(":audio-engine"))
    implementation(libs.lwjgl.core)
    implementation(libs.lwjgl.openal)
    implementation(libs.lwjgl.stb)
    implementation(libs.jlayer)
    implementation(libs.jflac.codec)

    runtimeOnly("org.lwjgl:lwjgl:${libs.versions.lwjgl.get()}:natives-windows")
    runtimeOnly("org.lwjgl:lwjgl-openal:${libs.versions.lwjgl.get()}:natives-windows")
    runtimeOnly("org.lwjgl:lwjgl-stb:${libs.versions.lwjgl.get()}:natives-windows")

    testImplementation(libs.kotlin.test)
    testImplementation(platform(libs.junit.bom))
    testImplementation(libs.junit.jupiter)
}

java {
    toolchain { languageVersion.set(JavaLanguageVersion.of(17)) }
}

tasks.register<JavaExec>("openAlSmoke") {
    group = "verification"
    description = "Runs opt-in OpenAL native smoke checks"
    dependsOn("classes")
    classpath = sourceSets.main.get().runtimeClasspath
    workingDir = rootDir
    mainClass.set("org.oncraft.audio.openal.OpenAlSmokeKt")
}
