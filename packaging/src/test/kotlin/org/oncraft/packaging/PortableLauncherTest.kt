package org.oncraft.packaging

import org.junit.jupiter.api.Assumptions.assumeTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.nio.file.Files
import java.nio.file.Path
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class PortableLauncherTest {
    private val driveLetter = Regex("[A-Za-z]:\\\\")

    @Test
    fun `batch launcher is self-contained and preset-aware`() {
        val bat = PortableLauncher.playForzaBat()

        assertTrue(bat.contains("%~dp0scripts\\Start-OnCraftPortable.ps1"), bat)
        assertTrue(bat.contains("-Preset \"%~dp0config\\forza-superbee.preset.json\""), bat)
        assertTrue(bat.contains("%*"), "Launcher must forward user switches")
        assertTrue(bat.contains("runtime\\bin\\java.exe"), "Batch comment should document bundled runtime preference")
        assertFalse(bat.contains("Start-OnCraftNative.ps1"), "Repository-only launcher must not be referenced")
        assertFalse(bat.contains("gradlew"), "Portable launcher must not call Gradle")
        assertFalse(driveLetter.containsMatchIn(bat), "Hard-coded absolute path in launcher:\n$bat")
        assertTrue(bat.contains("\r\n"), "Windows launcher must use CRLF line endings")
    }

    @Test
    fun `packaged powershell launcher resolves paths relative to itself`() {
        val script = PortableLauncher.startScript()

        assertTrue(script.contains("\$PSScriptRoot"), "Script must resolve its own directory")
        assertTrue(script.contains("Join-Path \$root 'oncraft-native.exe'"), script)
        assertTrue(script.contains("Join-Path \$root 'app\\lib\\*'"), script)
        assertTrue(script.contains("config\\forza-superbee.preset.json") || script.contains("'config\\forza-superbee.preset.json'"), script)
        assertTrue(script.contains("--race"), "Smoke and window runs must use race mode")
        assertTrue(script.contains("--connect-seconds 4"), "Smoke mode must stay headless and bounded")
        assertTrue(script.contains("SMOKE PASS") && script.contains("SMOKE FAIL"), script)
        assertFalse(script.contains("gradlew"), "Portable launcher must not call Gradle")
        assertFalse(script.contains("Start-OnCraftNative"), "Repository-only launcher must not be referenced")
        assertFalse(
            Regex("[A-Za-z]:\\\\Users").containsMatchIn(script),
            "Launcher must not hard-code a checkout path:\n$script",
        )
        assertTrue(script.contains("\r\n"), "Windows launcher must use CRLF line endings")
    }

    @Test
    fun `launcher prefers bundled runtime before system JDK resolution`() {
        val script = PortableLauncher.startScript()
        val resolverStart = script.indexOf("function Resolve-JavaExecutable")
        assertTrue(resolverStart >= 0, "Launcher must define Resolve-JavaExecutable")
        val resolverEnd = script.indexOf("function Show-LogTail", resolverStart)
        assertTrue(resolverEnd > resolverStart, "Resolver must precede Show-LogTail")
        val resolver = script.substring(resolverStart, resolverEnd)

        assertTrue(resolver.contains("Join-Path \$root 'runtime\\bin\\java.exe'"), resolver)
        val bundledCheck = resolver.indexOf("runtime\\bin\\java.exe")
        val fallback = resolver.indexOf("Find-Jdk")
        assertTrue(bundledCheck >= 0 && fallback > bundledCheck, resolver)
        assertTrue(resolver.contains("return \$bundled"), resolver)
        val launchBlock = script.substring(script.indexOf("\$stamp = Get-Date"))
        assertTrue(launchBlock.contains("Resolve-JavaExecutable"), launchBlock)
        assertFalse(
            launchBlock.contains("Find-Jdk"),
            "Main launch path must call Resolve-JavaExecutable, not Find-Jdk directly",
        )
    }

    @Test
    fun `powershell launcher resolves the bundled runtime even without system JDK`(@TempDir temp: Path) {
        assumeTrue(System.getProperty("os.name").lowercase().contains("win"), "PowerShell launcher is Windows-only")
        val scriptDir = temp.resolve("scripts")
        Files.createDirectories(scriptDir)
        val scriptFile = scriptDir.resolve("Start-OnCraftPortable.ps1")
        Files.writeString(scriptFile, PortableLauncher.startScript())
        val runtimeJava = temp.resolve("runtime/bin/java.exe")
        Files.createDirectories(runtimeJava.parent)
        Files.writeString(runtimeJava, "fake bundled java")

        val builder = ProcessBuilder(
            "powershell.exe",
            "-NoLogo",
            "-NoProfile",
            "-ExecutionPolicy",
            "Bypass",
            "-File",
            scriptFile.toString(),
            "-ResolveJavaOnly",
        )
        builder.directory(temp.toFile())
        builder.redirectErrorStream(true)
        val env = builder.environment()
        // Simulate a machine without a system JDK, then verify the bundled path still wins.
        env.remove("JAVA_HOME")
        env["PATH"] = listOf(
            System.getenv("SystemRoot") ?: "C:\\Windows",
            "${System.getenv("SystemRoot") ?: "C:\\Windows"}\\System32",
            "${System.getenv("SystemRoot") ?: "C:\\Windows"}\\System32\\WindowsPowerShell\\v1.0",
        ).joinToString(";")
        val process = builder.start()
        val output = process.inputStream.use { it.readBytes().toString(Charsets.UTF_8) }
        val exitCode = process.waitFor()

        assertEquals(0, exitCode, output)
        assertTrue(output.contains("Using bundled runtime:"), output)
        val expectedRuntimeJava = runtimeJava.toRealPath().toString()
        assertTrue(output.contains(expectedRuntimeJava), "expected bundled runtime: $expectedRuntimeJava\n$output")
        assertFalse(output.contains("Using JDK:"), output)
    }

    @Test
    fun `readme documents bundled runtime, fallback, controls and the bundled preset`() {
        val readme = PortableReadme.render("0.1.0-SNAPSHOT")

        assertTrue(readme.contains("JDK 17"), "Fallback JDK requirement must be documented")
        assertTrue(readme.contains("bundled OpenJDK runtime"), readme)
        assertTrue(readme.contains("runtime\\bin\\java.exe"), readme)
        assertTrue(readme.contains("OPENJDK-RUNTIME-NOTICE.txt"), readme)
        assertTrue(readme.contains("play-forza.bat"))
        assertTrue(readme.contains("W/S") || (readme.contains("W ") && readme.contains("S ")))
        assertTrue(readme.contains("Space"))
        assertTrue(readme.contains("Forza"))
        assertTrue(readme.contains("1970 Dodge Super Bee"))
        assertTrue(readme.contains("manifest.sha256"))
        assertTrue(readme.contains("Windows x86-64"))
        assertTrue(readme.contains("\r\n"), "Readme must use CRLF line endings")
    }
}
