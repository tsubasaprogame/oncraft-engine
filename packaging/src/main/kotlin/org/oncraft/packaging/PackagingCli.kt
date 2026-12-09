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

private fun parseOptions(args: Array<String>): Map<String, String> {
    val options = LinkedHashMap<String, String>()
    var index = 0
    while (index < args.size) {
        val name = args[index]
        require(name.startsWith("--")) { "Unexpected argument: $name" }
        require(index + 1 < args.size) { "Missing value for $name" }
        val key = name.removePrefix("--")
        require(options.put(key, args[index + 1]) == null) { "Duplicate option: $name" }
        index += 2
    }
    return options
}

private fun requireOption(options: Map<String, String>, name: String): String {
    val value = options[name]
    require(!value.isNullOrBlank()) { "Missing required option --$name" }
    return value
}
