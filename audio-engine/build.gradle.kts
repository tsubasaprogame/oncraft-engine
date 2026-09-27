plugins {
    alias(libs.plugins.kotlin.jvm)
}
dependencies {
    implementation(project(":core"))
    // c.8.7: mp3spi для MP3-музыки. WAV загружается с обходом этого SPI (см. loadStream).
    implementation("com.googlecode.soundlibs:mp3spi:1.9.5.4")
}
java {
    toolchain { languageVersion.set(JavaLanguageVersion.of(17)) }
}
