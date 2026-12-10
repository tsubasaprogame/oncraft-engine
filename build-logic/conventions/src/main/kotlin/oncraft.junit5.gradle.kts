import org.gradle.api.artifacts.VersionCatalogsExtension

/**
 * Minimal JUnit 5 test wiring shared by every OnCraft JVM module.
 *
 * The dependency versions stay in `gradle/libs.versions.toml`; this plugin only
 * removes the repeated three-line `testImplementation` boilerplate. Modules that
 * need extra test-only dependencies (Jackson, coroutines, Compose) declare them
 * explicitly after applying the convention.
 */
val libs = extensions.getByType<VersionCatalogsExtension>().named("libs")

dependencies {
    "testImplementation"(libs.findLibrary("kotlin-test").get())
    "testImplementation"(platform(libs.findLibrary("junit-bom").get()))
    "testImplementation"(libs.findLibrary("junit-jupiter").get())
}

tasks.withType<Test>().configureEach {
    useJUnitPlatform()
}
