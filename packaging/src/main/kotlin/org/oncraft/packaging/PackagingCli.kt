package org.oncraft.packaging

import java.nio.file.Path
import kotlin.system.exitProcess

/**
 * Command-line entry point used by packaging tasks.
 *
 * Gradle passes paths to already-built artifacts; archive assembly/validation lives in Kotlin.
 * Defaults preserve the race-demo package for backward compatibility.
 */
private val USAGE = listOf(
    "Usage: PackagingCli",
    "  --output <zip>",
    "  --app-install <dir>            (or legacy --race-demo-install)",
    "  --native-exe <file>",
    "  --runtime-image <dir>",
    "  --version <version>",
    "  [--preset <file>]              optional preset file to bundle",
    "  [--root-prefix <name>]         default: oncraft-race-demo",
    "  [--launcher-bat <name>]        default: play-forza.bat",
    "  [--launcher-script <path>]     default: scripts/Start-OnCraftPortable.ps1",
    "  [--preset-archive-path <path>] default: config/forza-superbee.preset.json",
    "  [--app-bat <relative>]         default: bin/race-demo.bat",
    "  [--readme-file <file>]         optional override for README.txt content",
    "  [--launcher-bat-file <file>]   optional override for launcher .bat content",
    "  [--launcher-script-file <file>] optional override for launcher script content",
).joinToString("\n")

fun main(args: Array<String>) {
    val options = try {
        parseOptions(args)
    } catch (error: IllegalArgumentException) {
        System.err.println("packaging: ${error.message}")
        System.err.println(USAGE.trim())
        exitProcess(2)
    }

    try {
        val output = Path.of(requireOption(options, "output"))
        val version = requireOption(options, "version")
        val appInstall = options["app-install"] ?: options["race-demo-install"]
            ?: throw IllegalArgumentException("Missing required argument: --app-install")
        val spec = PortablePackageSpec(
            rootPrefix = options["root-prefix"] ?: "oncraft-race-demo",
            launcherBat = options["launcher-bat"] ?: "play-forza.bat",
            launcherScript = options["launcher-script"] ?: "scripts/Start-OnCraftPortable.ps1",
            presetArchivePath = options["preset-archive-path"] ?: "config/forza-superbee.preset.json",
            appBatRelativePath = options["app-bat"] ?: "bin/race-demo.bat",
            readme = { v -> options["readme-file"]?.let { Path.of(it).toFile().readText() } ?: PortableReadme.render(v) },
            launcherBatContent = { options["launcher-bat-file"]?.let { Path.of(it).toFile().readText() } ?: PortableLauncher.playForzaBat() },
            launcherScriptContent = { options["launcher-script-file"]?.let { Path.of(it).toFile().readText() } ?: PortableLauncher.startScript() },
        )
        val preset = options["preset"]?.takeIf { it.isNotBlank() }?.let { Path.of(it) }
        val plan = PortablePackagePlan.create(
            spec = spec,
            version = version,
            appInstall = Path.of(appInstall),
            nativeExe = Path.of(requireOption(options, "native-exe")),
            preset = preset,
            runtimeImage = Path.of(requireOption(options, "runtime-image")),
        )
        val result = PortableArchive.build(plan.rootName, plan.entries, output)
        println(
            "packaging: wrote ${result.path} " +
                "(${result.sizeBytes} bytes, ${result.entries.size} entries, " +
                "manifest lines ${result.manifest.lineSequence().count { it.isNotBlank() }})",
        )
    } catch (error: Exception) {
        System.err.println("packaging: ${error.message}")
        exitProcess(1)
    }
}
