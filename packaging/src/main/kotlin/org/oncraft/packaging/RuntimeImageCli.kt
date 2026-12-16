package org.oncraft.packaging

import java.nio.file.Files
import java.nio.file.Path
import kotlin.system.exitProcess

private val USAGE = listOf(
    "Usage: RuntimeImageCli",
    "  --race-demo-install <dir>",
    "  --output <dir>",
).joinToString("\n")

/**
 * Command-line entry point used by `:packaging:buildRuntimeImage`.
 *
 * Resolves the build JDK, computes the minimal module set from the installed race-demo jars
 * with `jdeps` and creates the stripped jlink image that becomes `runtime/` in the archive.
 */
fun main(args: Array<String>) {
    val options = try {
        parseOptions(args)
    } catch (error: IllegalArgumentException) {
        System.err.println("packaging runtime: ${error.message}")
        System.err.println(USAGE.trim())
        exitProcess(2)
    }

    try {
        val raceDemoInstall = Path.of(requireOption(options, "race-demo-install"))
        val output = Path.of(requireOption(options, "output"))
        val jdkHome = PortableRuntime.resolveJdkHome(
            envJavaHome = System.getenv("JAVA_HOME"),
            javaHomeProperty = System.getProperty("java.home"),
        )
        PortableRuntime.requireJdeps(jdkHome)
        val modules = PortableRuntime.computeModules(jdkHome, raceDemoInstall)
        println("packaging runtime: JDK $jdkHome, modules=${modules.joinToString(",")}")
        val built = PortableRuntime.buildImage(jdkHome, modules, output)
        val files = Files.walk(output).use { stream ->
            stream.filter { Files.isRegularFile(it) }.count()
        }
        println("packaging runtime: wrote $output (${files} files, modules=${built.joinToString(",")})")
    } catch (error: Exception) {
        System.err.println("packaging runtime: ${error.message}")
        exitProcess(1)
    }
}
