package org.oncraft.packaging

import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.nio.file.Files
import java.nio.file.Path
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class PortablePackagePlanTest {
    @Test
    fun `plan lists distribution, native, preset and generated launchers`(@TempDir temp: Path) {
        val install = distribution(temp)
        val nativeExe = Files.write(temp.resolve("oncraft-native.exe"), byteArrayOf(1, 2, 3))
        val preset = Files.writeString(temp.resolve("forza-superbee.preset.json"), """{"schemaVersion":1}""")

        val plan = PortablePackagePlan.create("1.2.3", install, nativeExe, preset)

        assertEquals("oncraft-race-demo-1.2.3-windows-x64", plan.rootName)
        val paths = plan.entries.map { it.path }
        assertEquals(paths.sorted(), paths, "Plan entries must already be sorted")
        assertTrue("app/bin/race-demo.bat" in paths)
        assertTrue("app/bin/race-demo" in paths)
        assertTrue("app/lib/race-demo.jar" in paths)
        assertTrue("app/lib/kotlin-stdlib.jar" in paths)
        assertTrue(PortableLayout.NATIVE_EXE in paths)
        assertTrue(PortableLayout.PRESET in paths)
        assertTrue(PortableLayout.LAUNCHER in paths)
        assertTrue(PortableLayout.LAUNCHER_SCRIPT in paths)
        assertTrue(PortableLayout.README in paths)
        assertTrue(paths.none { it.contains('\\') }, "Plan paths must use forward slashes: $paths")
        assertTrue(paths.none { it.startsWith("/") || Regex("[A-Za-z]:").containsMatchIn(it) })
    }

    @Test
    fun `plan skips OS junk and never includes build or temp files`(@TempDir temp: Path) {
        val install = distribution(temp)
        Files.writeString(install.resolve("Thumbs.db"), "junk")
        Files.writeString(install.resolve(".DS_Store"), "junk")
        Files.writeString(install.resolve("lib/desktop.ini"), "junk")
        val nativeExe = Files.write(temp.resolve("oncraft-native.exe"), byteArrayOf(1))
        val preset = Files.writeString(temp.resolve("forza-superbee.preset.json"), "{}")

        val paths = PortablePackagePlan.create("1.0", install, nativeExe, preset)
            .entries.map { it.path }

        assertFalse(paths.any { it.endsWith("Thumbs.db") || it.endsWith(".DS_Store") || it.endsWith("desktop.ini") })
        assertTrue(paths.none { it.contains("build/") || it.contains(".tmp") || it.contains(".gradle") })
    }

    @Test
    fun `plan rejects an install directory without the launcher script`(@TempDir temp: Path) {
        val install = temp.resolve("install/race-demo")
        Files.createDirectories(install.resolve("lib"))
        Files.writeString(install.resolve("lib/race-demo.jar"), "jar")
        val nativeExe = Files.write(temp.resolve("oncraft-native.exe"), byteArrayOf(1))
        val preset = Files.writeString(temp.resolve("preset.json"), "{}")

        val error = assertFailsWith<IllegalArgumentException> {
            PortablePackagePlan.create("1.0", install, nativeExe, preset)
        }
        assertTrue(error.message!!.contains("bin/race-demo.bat"), error.message)
    }

    @Test
    fun `plan rejects a missing native executable`(@TempDir temp: Path) {
        val install = distribution(temp)
        val preset = Files.writeString(temp.resolve("preset.json"), "{}")

        val error = assertFailsWith<IllegalArgumentException> {
            PortablePackagePlan.create("1.0", install, temp.resolve("missing.exe"), preset)
        }
        assertTrue(error.message!!.contains("oncraft-native.exe"), error.message)
    }

    private fun distribution(temp: Path): Path {
        val install = temp.resolve("install/race-demo")
        Files.createDirectories(install.resolve("bin"))
        Files.createDirectories(install.resolve("lib"))
        Files.writeString(install.resolve("bin/race-demo.bat"), "@echo off")
        Files.writeString(install.resolve("bin/race-demo"), "#!/bin/sh")
        Files.writeString(install.resolve("lib/race-demo.jar"), "jar")
        Files.writeString(install.resolve("lib/kotlin-stdlib.jar"), "jar")
        return install
    }
}
