package org.oncraft.packaging

import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.nio.file.Files
import java.nio.file.Path
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class PortablePackageSpecTest {
    @Test
    fun `generic spec packages custom app install and launcher names`(@TempDir temp: Path) {
        val install = temp.resolve("install/iron-yard-demo")
        Files.createDirectories(install.resolve("bin"))
        Files.createDirectories(install.resolve("lib"))
        Files.writeString(install.resolve("bin/iron-yard-demo.bat"), "@echo off\r\n")
        Files.writeString(install.resolve("bin/iron-yard-demo"), "#!/bin/sh\n")
        Files.writeString(install.resolve("lib/iron-yard-demo.jar"), "jar")

        val runtime = temp.resolve("runtime")
        Files.createDirectories(runtime.resolve("bin"))
        Files.createDirectories(runtime.resolve("legal/java.base"))
        Files.write(runtime.resolve("bin/java.exe"), byteArrayOf(1))
        Files.writeString(runtime.resolve("legal/java.base/LICENSE"), "license")
        Files.writeString(runtime.resolve("release"), "JAVA_VERSION=\"21\"")

        val nativeExe = Files.write(temp.resolve("oncraft-native.exe"), byteArrayOf(1, 2, 3))
        val preset = Files.writeString(temp.resolve("preset.json"), "{}")

        val spec = PortablePackageSpec(
            rootPrefix = "oncraft-iron-yard-demo",
            launcherBat = "play-iron-yard-portable.bat",
            launcherScript = "scripts/Start-IronYardPortable.ps1",
            presetArchivePath = "config/iron-yard.preset.json",
            appBatRelativePath = "bin/iron-yard-demo.bat",
            readme = { v -> "IRON YARD $v\n" },
            launcherBatContent = { "@echo off\r\necho hi\r\n" },
            launcherScriptContent = { "Write-Host hi\r\n" },
        )

        val plan = PortablePackagePlan.create(spec, "0.1.0", install, nativeExe, preset, runtime)

        assertEquals("oncraft-iron-yard-demo-0.1.0-windows-x64", plan.rootName)
        val paths = plan.entries.map { it.path }
        assertTrue("app/bin/iron-yard-demo.bat" in paths)
        assertTrue("play-iron-yard-portable.bat" in paths)
        assertTrue("scripts/Start-IronYardPortable.ps1" in paths)
        assertTrue("config/iron-yard.preset.json" in paths)
        assertTrue("runtime/bin/java.exe" in paths)
        assertTrue("oncraft-native.exe" in paths)
    }
}
