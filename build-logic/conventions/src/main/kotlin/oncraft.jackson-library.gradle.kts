import org.gradle.api.artifacts.VersionCatalogsExtension

/**
 * Kotlin library with the project-standard Jackson setup:
 * `jackson-databind` is part of the public model surface (`api`) and the Kotlin
 * module is an implementation detail. Modules that need a different scope keep
 * their explicit declarations instead of applying this convention.
 */
plugins {
    id("oncraft.kotlin-library")
}

val libs = extensions.getByType<VersionCatalogsExtension>().named("libs")

dependencies {
    "api"(libs.findLibrary("jackson-databind").get())
    "implementation"(libs.findLibrary("jackson-module-kotlin").get())
}
