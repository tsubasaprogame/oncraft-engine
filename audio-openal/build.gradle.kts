import org.gradle.api.artifacts.component.ModuleComponentIdentifier
import java.io.IOException

plugins {
    alias(libs.plugins.kotlin.jvm)
}

// LGPL-2.1 codecs (JLayer/jFLAC) are NOT dependencies of this module. WAV and
// OGG are decoded by in-module providers backed by the JDK and LWJGL
// stb_vorbis; MP3/FLAC use the permissive native cdylib built from
// render-client-rs/crates/audio-codecs-native (minimp3 MIT, claxon Apache-2.0).
val lgplAudioCodecs = providers.gradleProperty("oncraft.audio.lgplCodecs")
    .map(String::toBoolean)
    .getOrElse(false)
val nativeSkip = providers.gradleProperty("oncraft.audio.native.skip")
    .map(String::toBoolean)
    .getOrElse(false)
val nativeProfile = providers.gradleProperty("oncraft.audio.native.profile")
    .getOrElse("release")

val nativePlatform = run {
    val os = System.getProperty("os.name").lowercase()
    val arch = System.getProperty("os.arch").lowercase()
    val osName = when {
        os.contains("win") -> "windows"
        os.contains("mac") || os.contains("darwin") -> "macos"
        else -> "linux"
    }
    val archName = when (arch) {
        "amd64", "x86_64", "x86-64" -> "x86_64"
        "aarch64", "arm64" -> "aarch64"
        else -> arch
    }
    "$osName-$archName"
}
val nativeLibraryFileName = when {
    nativePlatform.startsWith("windows-") -> "oncraft_audio_codecs.dll"
    nativePlatform.startsWith("macos-") -> "liboncraft_audio_codecs.dylib"
    else -> "liboncraft_audio_codecs.so"
}
val nativeCargoProfileDir = if (nativeProfile == "debug") "debug" else "release"
val nativeWorkspace = rootProject.file("render-client-rs")
val nativeResourcesDir = layout.buildDirectory.dir("generated/native-resources")

dependencies {
    api(project(":audio-engine"))
    implementation(libs.lwjgl.core)
    implementation(libs.lwjgl.openal)
    implementation(libs.lwjgl.stb)

    runtimeOnly("org.lwjgl:lwjgl:${libs.versions.lwjgl.get()}:natives-windows")
    runtimeOnly("org.lwjgl:lwjgl-openal:${libs.versions.lwjgl.get()}:natives-windows")
    runtimeOnly("org.lwjgl:lwjgl-stb:${libs.versions.lwjgl.get()}:natives-windows")

    // Opt-in only, for private local builds that also want the LGPL path:
    //   -Poncraft.audio.lgplCodecs=true
    // A public/permissive export must omit the flag and the module.
    if (lgplAudioCodecs) {
        runtimeOnly(project(":audio-codecs-lgpl"))
    }

    testImplementation(libs.kotlin.test)
    testImplementation(platform(libs.junit.bom))
    testImplementation(libs.junit.jupiter)
}

java {
    toolchain { languageVersion.set(JavaLanguageVersion.of(17)) }
}

if (!nativeSkip) {
    sourceSets.main {
        resources.srcDir(nativeResourcesDir)
    }
}

/**
 * Builds the permissive MP3/FLAC cdylib and stages it as a JVM resource:
 * `native/<os>-<arch>/oncraft_audio_codecs.{dll,so,dylib}`.
 *
 * cargo is a build prerequisite (same Rust toolchain as the native renderer).
 * Use -Poncraft.audio.native.skip=true for environments that intentionally
 * build without Rust; runtime then reports MP3/FLAC as unsupported instead of
 * crashing.
 */
val buildNativeAudioCodecs by tasks.registering {
    group = "build"
    description = "Builds the permissive MP3/FLAC JNI cdylib and stages it under resources/native."
    onlyIf { !nativeSkip }
    inputs.file(nativeWorkspace.resolve("Cargo.toml"))
    inputs.file(nativeWorkspace.resolve("Cargo.lock"))
    inputs.dir(nativeWorkspace.resolve("crates/audio-codecs-native"))
    outputs.dir(nativeResourcesDir)
    doLast {
        val cargo = System.getenv("CARGO")?.takeIf { it.isNotBlank() } ?: "cargo"
        val command = mutableListOf(
            cargo,
            "build",
            "--manifest-path",
            nativeWorkspace.resolve("Cargo.toml").absolutePath,
            "--locked",
            "-p",
            "oncraft-audio-codecs-native",
        )
        if (nativeCargoProfileDir == "release") command += "--release"

        val process = try {
            ProcessBuilder(command)
                .directory(nativeWorkspace)
                .inheritIO()
                .start()
        } catch (error: IOException) {
            throw GradleException(
                "Cannot run '$cargo'. Install the Rust toolchain or pass " +
                    "-Poncraft.audio.native.skip=true to build without MP3/FLAC support.",
                error,
            )
        }
        val exitCode = process.waitFor()
        if (exitCode != 0) {
            throw GradleException(
                "cargo build failed with exit code $exitCode for oncraft-audio-codecs-native.",
            )
        }

        val built = nativeWorkspace.resolve("target/$nativeCargoProfileDir/$nativeLibraryFileName")
        if (!built.isFile) {
            throw GradleException("cargo succeeded but the native library was not found at $built")
        }
        val destination = nativeResourcesDir.get().dir("native/$nativePlatform").asFile
        destination.mkdirs()
        built.copyTo(destination.resolve(nativeLibraryFileName), overwrite = true)
    }
}

/**
 * Removes a previously staged DLL when the build explicitly skips native
 * codecs, so `-Poncraft.audio.native.skip=true` cannot silently reuse a stale
 * resource from an earlier build.
 */
val cleanSkippedNativeResources by tasks.registering(Delete::class) {
    onlyIf { nativeSkip }
    delete(nativeResourcesDir)
    delete(layout.buildDirectory.dir("resources/main/native"))
}

tasks.named<ProcessResources>("processResources") {
    dependsOn(buildNativeAudioCodecs)
    dependsOn(cleanSkippedNativeResources)
}

tasks.test {
    systemProperty("oncraft.audio.native.skip", nativeSkip.toString())
}

/**
 * Guards the permissive default: the runtime classpath of this module must not
 * contain the LGPL codec artifacts unless the optional module was explicitly
 * requested. CI runs this task through `check`.
 */
val verifyPermissiveRuntimeClasspath by tasks.registering {
    group = "verification"
    description = "Fails if :audio-openal runtimeClasspath contains LGPL audio codec jars."
    onlyIf { !lgplAudioCodecs }
    doLast {
        val forbiddenGroups = setOf("javazoom", "org.jflac")
        val artifacts = configurations.runtimeClasspath.get().resolvedConfiguration.resolvedArtifacts
        val offenders = artifacts.mapNotNull { artifact ->
            val id = artifact.id.componentIdentifier as? ModuleComponentIdentifier ?: return@mapNotNull null
            if (id.group in forbiddenGroups) "${id.group}:${id.module}:${id.version}" else null
        }
        check(offenders.isEmpty()) {
            "LGPL audio codecs leaked into the default :audio-openal runtime: $offenders. " +
                "Use -Poncraft.audio.lgplCodecs=true only for a private build, never for a public export."
        }
    }
}

tasks.named("check") {
    dependsOn(verifyPermissiveRuntimeClasspath)
}

tasks.register<JavaExec>("openAlSmoke") {
    group = "verification"
    description = "Runs opt-in OpenAL native smoke checks"
    dependsOn("classes")
    classpath = sourceSets.main.get().runtimeClasspath
    workingDir = rootDir
    mainClass.set("org.oncraft.audio.openal.OpenAlSmokeKt")
}
