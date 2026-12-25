package org.oncraft.packaging

import java.nio.file.Files
import java.nio.file.Path
import kotlin.system.exitProcess

private val USAGE = listOf(
    "Usage: RuntimeImageCli",
    "  --app-install <dir>   (or legacy --race-demo-install)",
    "  --output <dir>",
).joinToString("\n")

/**
 * Command-line entry point used by packaging runtime tasks.
 *
 * Resolves the build JDK, computes the minimal module set from the installed app jars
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
        val appInstall = Path.of(options["app-install"] ?: options["race-demo-install"]
            ?: throw IllegalArgumentException("Missing required argument: --app-install"))
        val output = Path.of(requireOption(options, "output"))
        val jdkHome = PortableRuntime.resolveJdkHome(
            envJavaHome = System.getenv("JAVA_HOME"),
            javaHomeProperty = System.getProperty("java.home"),
        )
        PortableRuntime.requireJdeps(jdkHome)
        val modules = PortableRuntime.computeModules(jdkHome, appInstall)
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
