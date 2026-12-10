import org.gradle.api.artifacts.VersionCatalogsExtension

plugins {
    `kotlin-dsl`
}

val libsCatalog = extensions.getByType<VersionCatalogsExtension>().named("libs")
val kotlinVersion = libsCatalog.findVersion("kotlin").get().requiredVersion

dependencies {
    // Keep the Kotlin Gradle plugin version in sync with gradle/libs.versions.toml.
    implementation("org.jetbrains.kotlin:kotlin-gradle-plugin:$kotlinVersion")
}
