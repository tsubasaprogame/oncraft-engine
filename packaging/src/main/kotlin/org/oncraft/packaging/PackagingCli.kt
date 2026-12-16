package org.oncraft.packaging

import java.nio.file.Path
import kotlin.system.exitProcess

/**
 * Command-line entry point used by `:packaging:distZip`.
 *
 * The Gradle task only passes the paths of already-built artifacts; archive assembly, layout
 * validation and manifest generation all live in testable Kotlin objects.
 */
private val USAGE = listOf(
    "Usage: PackagingCli",
    "  --output <zip>",
    "  --race-demo-install <dir>",
    "  --native-exe <file>",
    "  --preset <file>",
    "  --runtime-image <dir>",
    "  --version <version>",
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
        val plan = PortablePackagePlan.create(
            version = version,
            raceDemoInstall = Path.of(requireOption(options, "race-demo-install")),
            nativeExe = Path.of(requireOption(options, "native-exe")),
            preset = Path.of(requireOption(options, "preset")),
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
