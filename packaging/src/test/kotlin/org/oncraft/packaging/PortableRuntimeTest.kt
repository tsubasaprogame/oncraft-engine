package org.oncraft.packaging

import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.nio.file.Files
import java.nio.file.Path
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

class PortableRuntimeTest {
    private val windows = "Windows 11"

    @Test
    fun `resolveJdkHome prefers JAVA_HOME with jlink then falls back to java home`(@TempDir temp: Path) {
        val envJdk = fakeJdk(temp.resolve("env-jdk"), includeJlink = true)
        val propertyJdk = fakeJdk(temp.resolve("property-jdk"), includeJlink = true)
        val noJlink = fakeJdk(temp.resolve("jre-only"), includeJlink = false)

        assertEquals(
            envJdk.toAbsolutePath().normalize(),
            PortableRuntime.resolveJdkHome(envJdk.toString(), propertyJdk.toString(), windows),
        )
        assertEquals(
            propertyJdk.toAbsolutePath().normalize(),
            PortableRuntime.resolveJdkHome(noJlink.toString(), propertyJdk.toString(), windows),
        )
        assertEquals(
            propertyJdk.toAbsolutePath().normalize(),
            PortableRuntime.resolveJdkHome("Z:\\missing-jdk", propertyJdk.toString(), windows),
        )
        assertEquals(
            propertyJdk.toAbsolutePath().normalize(),
            PortableRuntime.resolveJdkHome("", propertyJdk.toString(), windows),
        )
    }

    @Test
    fun `resolveJdkHome fails clearly when jlink is missing`(@TempDir temp: Path) {
        val noJlink = fakeJdk(temp.resolve("jre-only"), includeJlink = false)

        val error = assertFailsWith<IllegalStateException> {
            PortableRuntime.resolveJdkHome(noJlink.toString(), temp.resolve("missing").toString(), windows)
        }
        assertTrue(error.message!!.contains("jlink was not found"), error.message)
        assertTrue(error.message!!.contains("JAVA_HOME"), error.message)
        assertTrue(error.message!!.contains("java.home"), error.message)
    }

    @Test
    fun `requireJdeps fails clearly when the selected JDK is missing jdeps`(@TempDir temp: Path) {
        val jdkWithoutJdeps = fakeJdk(temp.resolve("jdk"), includeJlink = true)
        Files.delete(jdkWithoutJdeps.resolve("bin/jdeps.exe"))

        val error = assertFailsWith<IllegalStateException> {
            PortableRuntime.requireJdeps(jdkWithoutJdeps, windows)
        }
        assertTrue(error.message!!.contains("jdeps is missing"), error.message)
        assertTrue(error.message!!.contains("JAVA_HOME"), error.message)
    }

    @Test
    fun `jdeps module output is parsed deterministically and validated`() {
        assertEquals(
            listOf("java.base", "java.desktop", "java.sql"),
            PortableRuntime.parseJdepsModules("java.sql, java.desktop,java.base\n"),
        )
        assertEquals(
            listOf("java.base", "jdk.unsupported"),
            PortableRuntime.parseJdepsModules("warning: ignored\njava.base,jdk.unsupported\n\n"),
        )
        assertFailsWith<IllegalArgumentException> { PortableRuntime.parseJdepsModules("  \n") }
        assertFailsWith<IllegalArgumentException> { PortableRuntime.parseJdepsModules("java.base;evil") }
    }

    @Test
    fun `jdeps command analyses the race-demo main jar with all lib jars on classpath`(@TempDir temp: Path) {
        val jdk = fakeJdk(temp.resolve("jdk"), includeJlink = true)
        Files.writeString(jdk.resolve("release"), "JAVA_VERSION=\"21.0.12.1\"\n")
        val install = fakeRaceDemoInstall(temp)

        val command = PortableRuntime.jdepsCommand(jdk, install, windows)
        val jdeps = jdk.resolve("bin/jdeps.exe").toString()

        assertEquals(jdeps, command.first())
        assertTrue(command.contains("--multi-release"))
        assertEquals("21", command[command.indexOf("--multi-release") + 1])
        assertTrue(command.contains("--ignore-missing-deps"))
        assertTrue(command.contains("--recursive"))
        assertTrue(command.contains("--print-module-deps"))
        assertEquals("${install.resolve("lib")}${java.io.File.separator}*", command[command.indexOf("--class-path") + 1])
        assertEquals(install.resolve("lib/race-demo-0.1.0.jar").toString(), command.last())
        assertTrue(command.none { it.contains("other-1.0.jar") })
    }

    @Test
    fun `computeModules invokes jdeps via fake runner and adds baseline`(@TempDir temp: Path) {
        val jdk = fakeJdk(temp.resolve("jdk"), includeJlink = true)
        Files.writeString(jdk.resolve("release"), "JAVA_VERSION=\"21.0.12.1\"\n")
        val install = fakeRaceDemoInstall(temp)
        var invoked: List<String>? = null

        val modules = PortableRuntime.computeModules(jdk, install) { command ->
            invoked = command
            CommandResult(0, "java.sql,java.desktop\n", "")
        }

        assertEquals(listOf("java.base", "java.desktop", "java.sql"), modules)
        assertTrue(invoked!!.contains("--print-module-deps"))
    }

    @Test
    fun `computeModules reports jdeps failure with output`(@TempDir temp: Path) {
        val jdk = fakeJdk(temp.resolve("jdk"), includeJlink = true)
        val install = fakeRaceDemoInstall(temp)

        val error = assertFailsWith<IllegalStateException> {
            PortableRuntime.computeModules(jdk, install) {
                CommandResult(1, "", "jdeps exploded")
            }
        }
        assertTrue(error.message!!.contains("jdeps failed"), error.message)
        assertTrue(error.message!!.contains("jdeps exploded"), error.message)
    }

    @Test
    fun `jlink command is deterministic and strips debug and docs`(@TempDir temp: Path) {
        val jdk = fakeJdk(temp.resolve("jdk"), includeJlink = true)
        val output = temp.resolve("runtime out")

        val command = PortableRuntime.jlinkCommand(jdk, listOf("java.sql", "java.base", "java.sql"), output)

        assertEquals(jdk.resolve("bin/jlink.exe").toString(), command.first())
        assertEquals("java.base,java.sql", command[command.indexOf("--add-modules") + 1])
        assertTrue(command.contains("--strip-debug"))
        assertTrue(command.contains("--no-header-files"))
        assertTrue(command.contains("--no-man-pages"))
        assertEquals(output.toAbsolutePath().normalize().toString(), command.last())
    }

    @Test
    fun `normalizeModules rejects empty or malformed module names`() {
        assertFailsWith<IllegalArgumentException> { PortableRuntime.normalizeModules(emptyList()) }
        assertFailsWith<IllegalArgumentException> { PortableRuntime.normalizeModules(listOf(" java.base ").map { it + ";rm" }) }
    }

    @Test
    fun `buildImage uses fake jlink runner, verifies layout and copies JDK NOTICE`(@TempDir temp: Path) {
        val jdk = fakeJdk(temp.resolve("jdk"), includeJlink = true)
        Files.writeString(jdk.resolve("NOTICE"), "Notices for Eclipse Temurin\n")
        val output = temp.resolve("build/runtime-image")
        Files.createDirectories(output.resolve("stale"))
        Files.writeString(output.resolve("stale/old.txt"), "old")
        var invoked: List<String>? = null

        val modules = PortableRuntime.buildImage(jdk, listOf("java.sql", "java.base"), output) { command ->
            invoked = command
            val target = Path.of(command.last())
            Files.createDirectories(target.resolve("bin"))
            Files.createDirectories(target.resolve("legal/java.base"))
            Files.writeString(target.resolve("bin/java.exe"), "fake-java")
            Files.writeString(target.resolve("legal/java.base/LICENSE"), "GPL-2.0")
            CommandResult(0, "", "")
        }

        assertEquals(listOf("java.base", "java.sql"), modules)
        assertTrue(invoked!!.contains("--output"))
        assertEquals("Notices for Eclipse Temurin\n", Files.readString(output.resolve("NOTICE")))
        assertTrue(Files.isRegularFile(output.resolve("bin/java.exe")))
        assertTrue(!Files.exists(output.resolve("stale")), "Stale output must be deleted before jlink")
    }

    @Test
    fun `buildImage fails and cleans partial output when jlink fails or layout is missing`(@TempDir temp: Path) {
        val jdk = fakeJdk(temp.resolve("jdk"), includeJlink = true)
        val output = temp.resolve("runtime-image")

        val failure = assertFailsWith<IllegalStateException> {
            PortableRuntime.buildImage(jdk, listOf("java.base"), output) {
                Files.createDirectories(Path.of(it.last()))
                CommandResult(1, "bad args", "jlink exploded")
            }
        }
        assertTrue(failure.message!!.contains("jlink failed"), failure.message)
        assertTrue(failure.message!!.contains("jlink exploded"), failure.message)
        assertTrue(!Files.exists(output))

        val missingLayout = assertFailsWith<IllegalStateException> {
            PortableRuntime.buildImage(jdk, listOf("java.base"), output) {
                Files.createDirectories(Path.of(it.last()).resolve("bin"))
                CommandResult(0, "", "")
            }
        }
        assertTrue(missingLayout.message!!.contains("bin/java.exe"), missingLayout.message)
        assertTrue(!Files.exists(output))
    }

    @Test
    fun `buildImage rejects a JDK without jlink`(@TempDir temp: Path) {
        val jdk = fakeJdk(temp.resolve("jdk"), includeJlink = false)

        val error = assertFailsWith<IllegalArgumentException> {
            PortableRuntime.buildImage(jdk, listOf("java.base"), temp.resolve("out")) { CommandResult(0, "", "") }
        }
        assertTrue(error.message!!.contains("jlink is missing"), error.message)
    }

    @Test
    fun `jdkFeatureVersion reads release file and handles legacy 1 x versions`(@TempDir temp: Path) {
        val jdk = fakeJdk(temp.resolve("jdk"), includeJlink = true)
        Files.writeString(jdk.resolve("release"), "IMPLEMENTOR=\"Eclipse Adoptium\"\nJAVA_VERSION=\"21.0.12.1\"\n")
        assertEquals(21, PortableRuntime.jdkFeatureVersion(jdk))
        Files.writeString(jdk.resolve("release"), "JAVA_VERSION=\"1.8.0_402\"\n")
        assertEquals(8, PortableRuntime.jdkFeatureVersion(jdk))
    }

    private fun fakeJdk(home: Path, includeJlink: Boolean): Path {
        Files.createDirectories(home.resolve("bin"))
        if (includeJlink) {
            Files.writeString(home.resolve("bin/jlink.exe"), "fake-jlink")
            Files.writeString(home.resolve("bin/jdeps.exe"), "fake-jdeps")
        }
        return home
    }

    private fun fakeRaceDemoInstall(temp: Path): Path {
        val install = temp.resolve("install/race-demo")
        Files.createDirectories(install.resolve("bin"))
        Files.createDirectories(install.resolve("lib"))
        Files.writeString(install.resolve("bin/race-demo.bat"), "@echo off")
        Files.writeString(install.resolve("lib/race-demo-0.1.0.jar"), "jar")
        Files.writeString(install.resolve("lib/other-1.0.jar"), "jar")
        return install
    }
}
