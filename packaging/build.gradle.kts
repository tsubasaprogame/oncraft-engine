import org.gradle.api.GradleException
import java.io.File

plugins {
    alias(libs.plugins.kotlin.jvm)
}

/**
 * Workstream K (packaging): a portable, deterministic Windows x86-64 archive for the
 * runnable race demo. The archive contains the `:race-demo` distribution, the release
 * `oncraft-native.exe`, the Forza preset and a self-contained launcher.
 *
 * All archive logic lives in `src/main/kotlin/org/oncraft/packaging` so JUnit can test it
 * without a GPU, cargo or Gradle. This script only assembles paths and the task graph.
 */

val archiveFileName = "oncraft-race-demo-${project.version}-windows-x64.zip"
val renderClientDir = rootDir.resolve("render-client-rs")
val nativeExe = renderClientDir.resolve("target/release/oncraft-native.exe")
val presetFile = rootDir.resolve("config/forza-superbee.preset.json")
val raceDemoInstall = project(":race-demo").layout.buildDirectory.dir("install/race-demo")

/**
 * Cargo is not guaranteed to be on PATH in IDE/CI shells; the repository launcher already
 * falls back to `%USERPROFILE%\.cargo\bin`. Resolve the same two locations here.
 */
fun resolveCargo(): String {
    val executable = if (System.getProperty("os.name").lowercase().contains("win")) "cargo.exe" else "cargo"
    val onPath = System.getenv("PATH")
        ?.split(File.pathSeparator)
        ?.mapNotNull { entry -> entry.takeIf { it.isNotBlank() }?.let { File(it, executable) } }
        ?.firstOrNull { it.isFile }
    if (onPath != null) {
        return onPath.absolutePath
    }
    val userHome = System.getProperty("user.home") ?: return executable
    val fallback = File(userHome, ".cargo/bin/$executable")
    return if (fallback.isFile) fallback.absolutePath else executable
}

val cargoBuildNative = tasks.register<Exec>("cargoBuildNative") {
    group = "distribution"
    description = "Builds the release oncraft-native.exe (Windows x86-64) with cargo."
    workingDir = renderClientDir
    inputs.files(
        fileTree(renderClientDir.resolve("crates")) {
            include("**/*.rs", "**/Cargo.toml", "**/build.rs")
        },
        renderClientDir.resolve("Cargo.toml"),
        renderClientDir.resolve("Cargo.lock"),
        renderClientDir.resolve("rust-toolchain.toml"),
    )
    outputs.file(nativeExe)
    doFirst {
        if (!System.getProperty("os.name").lowercase().contains("win")) {
            throw GradleException(
                "The portable race-demo package targets Windows x86-64; cargo would build a host binary. " +
                    "Run :packaging:distZip on Windows.",
            )
        }
    }
    commandLine(
        resolveCargo(),
        "build",
        "--manifest-path",
        renderClientDir.resolve("Cargo.toml").absolutePath,
        "-p",
        "oncraft-native",
        "--release",
    )
}

val distZip = tasks.register<JavaExec>("distZip") {
    group = "distribution"
    description = "Builds the deterministic portable Windows x86-64 race-demo zip."
    dependsOn(":race-demo:installDist", cargoBuildNative, tasks.named("classes"))

    classpath = sourceSets.main.get().runtimeClasspath
    mainClass.set("org.oncraft.packaging.PackagingCliKt")
    workingDir = rootDir

    val outputFile = layout.buildDirectory.file("distributions/$archiveFileName").get().asFile
    inputs.files(raceDemoInstall, nativeExe, presetFile)
    outputs.file(outputFile)

    args(
        "--output", outputFile.absolutePath,
        "--race-demo-install", raceDemoInstall.get().asFile.absolutePath,
        "--native-exe", nativeExe.absolutePath,
        "--preset", presetFile.absolutePath,
        "--version", project.version.toString(),
    )
}

tasks.register("distZipDependencyGraph") {
    group = "help"
    description = "Prints the task graph that produces the portable race-demo archive."
    dependsOn(distZip)
    doLast {
        println(":packaging:distZip")
        println("  -> :race-demo:installDist")
        println("  -> :packaging:cargoBuildNative (cargo build --release -p oncraft-native)")
        println("  -> :packaging:classes")
        println("output: ${layout.buildDirectory.file("distributions/$archiveFileName").get().asFile}")
    }
}

dependencies {
    testImplementation(libs.kotlin.test)
    testImplementation(platform(libs.junit.bom))
    testImplementation(libs.junit.jupiter)
}
