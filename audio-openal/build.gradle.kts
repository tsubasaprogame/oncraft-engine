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
