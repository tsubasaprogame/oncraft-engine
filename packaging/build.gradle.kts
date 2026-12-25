import org.gradle.api.GradleException
import java.io.File

plugins {
    alias(libs.plugins.kotlin.jvm)
}

/**
 * Workstream K (packaging): a portable, deterministic Windows x86-64 archive for the
 * runnable race demo. The archive contains the `:race-demo` distribution, a minimal
 * jlink Java runtime image (OpenJDK, GPLv2+CE scoped exception), the release
 * `oncraft-native.exe`, the Forza preset and a self-contained launcher.
 *
 * All archive logic lives in `src/main/kotlin/org/oncraft/packaging` so JUnit can test it
 * without a GPU, cargo, jlink or Gradle. This script only assembles paths and the task graph.
 */

val archiveFileName = "oncraft-race-demo-${project.version}-windows-x64.zip"
val renderClientDir = rootDir.resolve("render-client-rs")
val nativeExe = renderClientDir.resolve("target/release/oncraft-native.exe")
val presetFile = rootDir.resolve("config/forza-superbee.preset.json")
val raceDemoInstall = project(":race-demo").layout.buildDirectory.dir("install/race-demo")
val runtimeImageDir = layout.buildDirectory.dir("runtime-image").get().asFile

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

val buildRuntimeImage = tasks.register<JavaExec>("buildRuntimeImage") {
    group = "distribution"
    description = "Builds the minimal jlink Java runtime image bundled as runtime/ in the portable zip."
    dependsOn(":race-demo:installDist", tasks.named("classes"))

    classpath = sourceSets.main.get().runtimeClasspath
    mainClass.set("org.oncraft.packaging.RuntimeImageCliKt")
    workingDir = rootDir

    inputs.files(raceDemoInstall)
    inputs.property("jdkJavaVersion", System.getProperty("java.version") ?: "")
    inputs.property("jdkJavaHome", System.getProperty("java.home") ?: "")
    inputs.property("envJavaHome", System.getenv("JAVA_HOME") ?: "")
    outputs.dir(runtimeImageDir)

    args(
        "--race-demo-install", raceDemoInstall.get().asFile.absolutePath,
        "--output", runtimeImageDir.absolutePath,
    )
}

val distZip = tasks.register<JavaExec>("distZip") {
    group = "distribution"
    description = "Builds the deterministic portable Windows x86-64 race-demo zip."
    dependsOn(":race-demo:installDist", cargoBuildNative, buildRuntimeImage, tasks.named("classes"))

    classpath = sourceSets.main.get().runtimeClasspath
    mainClass.set("org.oncraft.packaging.PackagingCliKt")
    workingDir = rootDir

    val outputFile = layout.buildDirectory.file("distributions/$archiveFileName").get().asFile
    inputs.files(raceDemoInstall, nativeExe, presetFile, runtimeImageDir)
    outputs.file(outputFile)

    args(
        "--output", outputFile.absolutePath,
        "--race-demo-install", raceDemoInstall.get().asFile.absolutePath,
        "--native-exe", nativeExe.absolutePath,
        "--preset", presetFile.absolutePath,
        "--runtime-image", runtimeImageDir.absolutePath,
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
        println("  -> :packaging:buildRuntimeImage (jdeps + jlink runtime image)")
        println("  -> :packaging:classes")
        println("output: ${layout.buildDirectory.file("distributions/$archiveFileName").get().asFile}")
    }
}

dependencies {
    testImplementation(libs.kotlin.test)
    testImplementation(platform(libs.junit.bom))
    testImplementation(libs.junit.jupiter)
}


val ironYardInstall = project(":iron-yard-demo").layout.buildDirectory.dir("install/iron-yard-demo")
val ironYardArchiveFileName = "oncraft-iron-yard-demo-${project.version}-windows-x64.zip"

val writeIronYardPortableFiles = tasks.register("writeIronYardPortableFiles") {
    group = "distribution"
    description = "Writes launcher and README for the portable Iron Yard package."
    val outDir = layout.buildDirectory.dir("portable/iron-yard")
    outputs.dir(outDir)
    doLast {
        val dir = outDir.get().asFile
        dir.mkdirs()
        val bat = """
            @echo off
            rem OnCraft IRON YARD portable demo.
            rem Uses bundled runtime\bin\java.exe; falls back to JDK 17+ if runtime\ is absent.
            setlocal EnableExtensions
            powershell.exe -NoLogo -NoProfile -ExecutionPolicy Bypass -File "%~dp0scripts\Start-OnCraftPortable.ps1" -MainClass "org.oncraft.ironyard.demo.IronYardDemoMainKt" -AppLabel "IRON YARD demo" -ClientArgs "--window --width 1280 --height 700 --protocol auto --backend auto --port 4747 --iron-yard --no-audio --no-vsync" -SmokeClientArgs "--connect-seconds 4 --presentation --port 4747 --iron-yard" -SmokeSystemId "iron-yard" %*
            set "exit_code=%ERRORLEVEL%"
            set "PAUSE_ON_ERROR=1"
            echo %* | findstr /I /C:"-smoketest" >nul && set "PAUSE_ON_ERROR="
            if not "%exit_code%"=="0" if defined PAUSE_ON_ERROR pause
            exit /b %exit_code%
        """.trimIndent().replace("\n", "\r\n")
        File(dir, "play-iron-yard-portable.bat").writeText(bat, Charsets.UTF_8)
        File(dir, "README.txt").writeText(
            """
            OnCraft IRON YARD portable demo
            ===============================

            Portable Windows x86-64 package, version ${project.version}.

            Start
            -----
            Double-click play-iron-yard-portable.bat

            Smoke test:
                play-iron-yard-portable.bat -SmokeTest
            """.trimIndent().replace("\n", "\r\n"),
            Charsets.UTF_8,
        )
        val preset = layout.buildDirectory.file("portable/iron-yard/preset.json").get().asFile
        if (!preset.exists()) preset.writeText("{}\n")
    }
}

val buildIronYardRuntimeImage = tasks.register<JavaExec>("buildIronYardRuntimeImage") {
    group = "distribution"
    description = "Builds the minimal jlink Java runtime image for the Iron Yard portable zip."
    dependsOn(":iron-yard-demo:installDist", tasks.named("classes"))

    classpath = sourceSets.main.get().runtimeClasspath
    mainClass.set("org.oncraft.packaging.RuntimeImageCliKt")
    workingDir = rootDir

    val runtimeDir = layout.buildDirectory.dir("runtime-image-iron-yard").get().asFile
    inputs.files(ironYardInstall)
    inputs.property("jdkJavaVersion", System.getProperty("java.version") ?: "")
    inputs.property("jdkJavaHome", System.getProperty("java.home") ?: "")
    inputs.property("envJavaHome", System.getenv("JAVA_HOME") ?: "")
    outputs.dir(runtimeDir)

    args(
        "--app-install", ironYardInstall.get().asFile.absolutePath,
        "--output", runtimeDir.absolutePath,
    )
}

val distIronYardZip = tasks.register<JavaExec>("distIronYardZip") {
    group = "distribution"
    description = "Builds the deterministic portable Windows x86-64 Iron Yard demo zip."
    dependsOn(":iron-yard-demo:installDist", cargoBuildNative, buildIronYardRuntimeImage, writeIronYardPortableFiles, tasks.named("classes"))

    classpath = sourceSets.main.get().runtimeClasspath
    mainClass.set("org.oncraft.packaging.PackagingCliKt")
    workingDir = rootDir

    val outputFile = layout.buildDirectory.file("distributions/$ironYardArchiveFileName").get().asFile
    val runtimeDir = layout.buildDirectory.dir("runtime-image-iron-yard").get().asFile
    val filesDir = layout.buildDirectory.dir("portable/iron-yard").get().asFile
    inputs.files(ironYardInstall, nativeExe, runtimeDir, filesDir)
    outputs.file(outputFile)

    args(
        "--output", outputFile.absolutePath,
        "--app-install", ironYardInstall.get().asFile.absolutePath,
        "--native-exe", nativeExe.absolutePath,
        "--preset", layout.buildDirectory.file("portable/iron-yard/preset.json").get().asFile.absolutePath,
        "--runtime-image", runtimeDir.absolutePath,
        "--version", project.version.toString(),
        "--root-prefix", "oncraft-iron-yard-demo",
        "--launcher-bat", "play-iron-yard-portable.bat",
        "--launcher-script", "scripts/Start-OnCraftPortable.ps1",
        "--preset-archive-path", "config/preset.json",
        "--app-bat", "bin/iron-yard-demo.bat",
        "--readme-file", File(filesDir, "README.txt").absolutePath,
        "--launcher-bat-file", File(filesDir, "play-iron-yard-portable.bat").absolutePath,
    )
}


val jpackageIronYard = tasks.register("jpackageIronYardAppImage") {
    group = "distribution"
    description = "Builds a jpackage app-image for Iron Yard (requires JDK with jpackage)."
    dependsOn(":iron-yard-demo:installDist")
    val inputDir = ironYardInstall.map { it.dir("lib") }
    val outDir = layout.buildDirectory.dir("jpackage/iron-yard")
    inputs.dir(inputDir)
    outputs.dir(outDir)
    doLast {
        val jpackage = File(System.getProperty("java.home"), "bin/jpackage.exe")
        require(jpackage.isFile) { "jpackage not found: $jpackage (use a full JDK 17+)" }
        val dest = outDir.get().asFile
        dest.mkdirs()
        project.exec {
            commandLine(
                jpackage.absolutePath,
                "--type", "app-image",
                "--name", "OnCraftIronYard",
                "--input", inputDir.get().asFile.absolutePath,
                "--main-jar", "iron-yard-demo-${project.version}.jar",
                "--main-class", "org.oncraft.ironyard.demo.IronYardDemoMainKt",
                "--dest", dest.absolutePath,
                "--app-version", project.version.toString().replace("-SNAPSHOT", ".0"),
            )
        }
    }
}