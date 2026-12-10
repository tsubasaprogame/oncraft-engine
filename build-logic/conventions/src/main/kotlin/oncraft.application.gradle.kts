/**
 * Kotlin JVM module that is also a runnable application.
 *
 * The module still owns its `mainClass`, launcher arguments and any custom
 * `JavaExec` tasks; the convention only applies the shared Kotlin/test setup and
 * the `application` plugin so scripts stop repeating both.
 */
plugins {
    id("oncraft.kotlin-library")
    id("application")
}
