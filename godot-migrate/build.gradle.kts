plugins {
    id("oncraft.application")
}

/**
 * One-command Godot → OnCraft project/input migration tool.
 *
 * Parses a real Godot 4 `project.godot`, converts the `[input]` action map into
 * the canonical `oncraft.input-map` v1 document and writes a deterministic
 * migration report. It never opens a window, polls a device or touches a clock.
 */
application {
    applicationName = "oncraft-godot-migrate"
    mainClass.set("org.oncraft.migrate.godot.GodotMigrateMainKt")
}

tasks.named<JavaExec>("run") {
    workingDir = rootDir
}

dependencies {
    implementation(project(":core"))
    implementation(project(":input-actions"))
    implementation(project(":scene-model"))
    implementation(libs.jackson.databind)
    implementation(libs.jackson.module.kotlin)
}
