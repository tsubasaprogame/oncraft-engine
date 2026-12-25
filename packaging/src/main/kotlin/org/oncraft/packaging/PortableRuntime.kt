package org.oncraft.packaging

import java.io.File
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.StandardCopyOption
import java.util.Comparator

/** Result of invoking an external tool such as jdeps or jlink. */
data class CommandResult(val exitCode: Int, val stdout: String, val stderr: String)

/**
 * Builds and inspects the minimal self-contained Java runtime image bundled as `runtime/`
 * in the portable Windows package.
 *
 * The module set is computed with `jdeps` over the actual `:race-demo` distribution jars;
 * `jlink` then produces a stripped image from the same JDK. The heavy tools are invoked
 * directly through [ProcessBuilder] so the packaging module needs no extra Gradle plugin.
 */
object PortableRuntime {
    /** Modules that must always be present even if jdeps reports an empty closure. */
    val BASELINE_MODULES: List<String> = listOf("java.base")

    private val MODULE_NAME = Regex("[a-z][a-z0-9_.]*")

    fun executableName(baseName: String, osName: String = System.getProperty("os.name")): String =
        if (osName.lowercase().contains("win")) "$baseName.exe" else baseName

    /**
     * Resolves the full JDK used for jlink/jdeps: `JAVA_HOME` first when it contains
     * `bin/jlink`, otherwise the JVM running the build (`java.home`). Fails clearly when no
     * JDK with jlink is available instead of silently producing a JRE-less package.
     */
    fun resolveJdkHome(
        envJavaHome: String?,
        javaHomeProperty: String?,
        osName: String = System.getProperty("os.name"),
    ): Path {
        val jlinkName = executableName("jlink", osName)
        val candidates = listOfNotNull(
            envJavaHome?.takeIf { it.isNotBlank() }?.let { "JAVA_HOME=$it" to Path.of(it) },
            javaHomeProperty?.takeIf { it.isNotBlank() }?.let { "java.home=$it" to Path.of(it) },
        )
        for ((label, home) in candidates) {
            if (Files.isRegularFile(home.resolve("bin").resolve(jlinkName))) {
                return home.toAbsolutePath().normalize()
            }
        }
        val tried = candidates.joinToString(", ") { (label, home) ->
            "$label (missing bin/$jlinkName)"
        }.ifEmpty { "no JAVA_HOME or java.home value" }
        throw IllegalStateException(
            "jlink was not found; a full JDK 17+ is required to build the bundled runtime image. Tried: $tried",
        )
    }

    internal fun toolPath(jdkHome: Path, baseName: String, osName: String = System.getProperty("os.name")): Path =
        jdkHome.resolve("bin").resolve(executableName(baseName, osName))

    /** Fails clearly when the selected JDK has no `jdeps` tool. */
    fun requireJdeps(jdkHome: Path, osName: String = System.getProperty("os.name")): Path {
        val jdeps = toolPath(jdkHome, "jdeps", osName)
        check(Files.isRegularFile(jdeps)) {
            "jdeps is missing: $jdeps (install a full JDK 17+ and set JAVA_HOME)"
        }
        return jdeps
    }

    /** Major feature version of the JDK (e.g. 21 for 21.0.12.1) used for `jdeps --multi-release`. */
    fun jdkFeatureVersion(jdkHome: Path): Int {
        val release = jdkHome.resolve("release")
        if (Files.isRegularFile(release)) {
            val text = Files.readString(release)
            val match = Regex("""(?m)^JAVA_VERSION="?([^"\r\n]+)"?\s*$""").find(text)
            val version = match?.groupValues?.get(1)
            if (version != null) {
                val parts = version.split('.')
                val feature = if (parts.first() == "1" && parts.size > 1) parts[1] else parts.first()
                feature.toIntOrNull()?.let { return it }
            }
        }
        return Runtime.version().feature()
    }

    /**
     * Computes the jdeps command for an installed Gradle application distribution. Only the
     * main app jar (`<install-dir-name>-*.jar`, e.g. `race-demo-*.jar`) is passed as the
     * analysis root; every jar in `lib/` is on the classpath so transitive uses are included
     * without tripping over broken optional `module-info` descriptors.
     */
    fun jdepsCommand(
        jdkHome: Path,
        raceDemoInstall: Path,
        osName: String = System.getProperty("os.name"),
    ): List<String> {
        val installDir = raceDemoInstall
        val appName = installDir.fileName?.toString()?.takeIf { it.isNotBlank() } ?: "app"
        val lib = installDir.resolve("lib")
        require(Files.isDirectory(lib)) { "app lib directory is missing: $lib" }
        val jars = Files.list(lib).use { stream ->
            stream
                .filter { Files.isRegularFile(it) && it.fileName.toString().endsWith(".jar") }
                .sorted(Comparator.comparing { it.fileName.toString() })
                .toList()
        }
        require(jars.isNotEmpty()) { "app lib directory has no jars: $lib" }
        val mainJar = jars.firstOrNull { it.fileName.toString().startsWith("$appName-") }
            ?: throw IllegalArgumentException("main jar starting with '$appName-' is missing from $lib")
        val jdeps = toolPath(jdkHome, "jdeps", osName)
        return listOf(
            jdeps.toString(),
            "--multi-release",
            jdkFeatureVersion(jdkHome).toString(),
            "--ignore-missing-deps",
            "--recursive",
            "--print-module-deps",
            "--class-path",
            "$lib${File.separator}*",
            mainJar.toString(),
        )
    }

    fun parseJdepsModules(output: String): List<String> {
        val line = output.lineSequence()
            .map { it.trim() }
            .filter { it.isNotEmpty() }
            .lastOrNull()
            ?: throw IllegalArgumentException("jdeps produced no module list")
        val modules = line.split(',')
            .map { it.trim() }
            .filter { it.isNotEmpty() }
        require(modules.isNotEmpty()) { "jdeps produced an empty module list" }
        for (module in modules) {
            require(MODULE_NAME.matches(module)) { "Unexpected jdeps module name: '$module'" }
        }
        return modules.distinct().sorted()
    }

    fun computeModules(
        jdkHome: Path,
        raceDemoInstall: Path,
        runner: (List<String>) -> CommandResult = ::runCommand,
    ): List<String> {
        val command = jdepsCommand(jdkHome, raceDemoInstall)
        val result = runner(command)
        if (result.exitCode != 0) {
            throw IllegalStateException(
                "jdeps failed (exit ${result.exitCode}): ${summarize(result)}",
            )
        }
        val modules = parseJdepsModules(result.stdout).toMutableSet()
        modules.addAll(BASELINE_MODULES)
        return modules.sorted()
    }

    fun jlinkCommand(jdkHome: Path, modules: List<String>, output: Path): List<String> {
        val normalized = normalizeModules(modules)
        val jlink = toolPath(jdkHome, "jlink")
        return listOf(
            jlink.toString(),
            "--add-modules",
            normalized.joinToString(","),
            "--strip-debug",
            "--no-header-files",
            "--no-man-pages",
            "--output",
            output.toAbsolutePath().normalize().toString(),
        )
    }

    fun normalizeModules(modules: List<String>): List<String> {
        val normalized = modules.map { it.trim() }.filter { it.isNotEmpty() }.distinct().sorted()
        require(normalized.isNotEmpty()) { "Runtime module list must not be empty" }
        for (module in normalized) {
            require(MODULE_NAME.matches(module)) { "Unexpected runtime module name: '$module'" }
        }
        return normalized
    }

    /**
     * Recreates [output] from scratch and runs `jlink`. The resulting image must contain
     * `bin/java.exe` and `legal/java.base/LICENSE`; the JDK's root `NOTICE` (Temurin) is
     * copied next to the image when present so the archive carries the license texts.
     */
    fun buildImage(
        jdkHome: Path,
        modules: List<String>,
        output: Path,
        runner: (List<String>) -> CommandResult = ::runCommand,
    ): List<String> {
        val jlink = toolPath(jdkHome, "jlink")
        require(Files.isRegularFile(jlink)) {
            "jlink is missing: $jlink (install a full JDK 17+ and set JAVA_HOME)"
        }
        val normalized = normalizeModules(modules)
        val absoluteOutput = output.toAbsolutePath().normalize()
        deleteRecursively(absoluteOutput)
        Files.createDirectories(absoluteOutput.parent)
        val command = jlinkCommand(jdkHome, normalized, absoluteOutput)
        val result = runner(command)
        if (result.exitCode != 0) {
            deleteRecursively(absoluteOutput)
            throw IllegalStateException(
                "jlink failed (exit ${result.exitCode}): ${summarize(result)}",
            )
        }
        val javaExe = absoluteOutput.resolve("bin").resolve("java.exe")
        val license = absoluteOutput.resolve("legal").resolve("java.base").resolve("LICENSE")
        if (!Files.isRegularFile(javaExe)) {
            deleteRecursively(absoluteOutput)
            throw IllegalStateException("jlink output has no bin/java.exe: $absoluteOutput")
        }
        if (!Files.isRegularFile(license)) {
            deleteRecursively(absoluteOutput)
            throw IllegalStateException("jlink output has no legal/java.base/LICENSE: $absoluteOutput")
        }
        val jdkNotice = jdkHome.resolve("NOTICE")
        if (Files.isRegularFile(jdkNotice)) {
            Files.copy(jdkNotice, absoluteOutput.resolve("NOTICE"), StandardCopyOption.REPLACE_EXISTING)
        }
        return normalized
    }

    fun runCommand(command: List<String>): CommandResult {
        val process = ProcessBuilder(command)
            .redirectInput(ProcessBuilder.Redirect.from(File(if (System.getProperty("os.name").lowercase().contains("win")) "NUL" else "/dev/null")))
            .start()
        val stdout = StringBuilder()
        val reader = Thread {
            process.inputStream.bufferedReader().use { stdout.append(it.readText()) }
        }
        reader.start()
        val stderr = process.errorStream.bufferedReader().use { it.readText() }
        val exitCode = process.waitFor()
        reader.join()
        return CommandResult(exitCode, stdout.toString(), stderr)
    }

    private fun deleteRecursively(path: Path) {
        if (!Files.exists(path)) return
        Files.walk(path).use { stream ->
            stream.sorted(Comparator.reverseOrder()).forEach { Files.deleteIfExists(it) }
        }
    }

    private fun summarize(result: CommandResult): String {
        val combined = listOf(result.stdout.trim(), result.stderr.trim())
            .filter { it.isNotEmpty() }
            .joinToString(" | ")
        return if (combined.isEmpty()) "no output" else combined.take(2000)
    }
}
