import org.jetbrains.kotlin.gradle.dsl.KotlinJvmProjectExtension

/**
 * Plain Kotlin/JVM library convention: Kotlin plugin, Java 17 toolchain and the
 * shared JUnit 5 test wiring. No domain, UI or renderer dependency is added.
 */
plugins {
    id("org.jetbrains.kotlin.jvm")
    id("oncraft.junit5")
}

extensions.configure<KotlinJvmProjectExtension> {
    jvmToolchain(17)
}
