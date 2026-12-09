package org.oncraft.packaging

import org.junit.jupiter.api.Test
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
    fun `readme documents runtime, controls and the bundled preset`() {
        val readme = PortableReadme.render("0.1.0-SNAPSHOT")

        assertTrue(readme.contains("JDK 17"))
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
