package org.oncraft.packaging

import java.nio.charset.StandardCharsets

/**
 * Generates the two launcher files shipped in the portable package.
 *
 * Both files resolve every path relative to their own location (`%~dp0` in batch and
 * `$PSScriptRoot` in PowerShell), so the package keeps working after extraction anywhere on
 * disk. They never reference Gradle, the repository or an absolute drive letter.
 */
object PortableLauncher {
    private const val SCRIPT_RESOURCE = "/org/oncraft/packaging/Start-OnCraftPortable.ps1"

    /** Thin batch wrapper around the packaged PowerShell launcher. */
    fun playForzaBat(): String = windowsLines(
        """
        @echo off
        rem OnCraft race demo - Forza Super Bee telemetry preset.
        rem Run from the extracted package. Uses the bundled runtime\bin\java.exe;
        rem falls back to JDK 17+ (JAVA_HOME or PATH) only if runtime\ is absent.
        rem
        rem Examples:
        rem   play-forza.bat
        rem   play-forza.bat -SmokeTest
        rem   play-forza.bat -Port 4750
        rem   play-forza.bat -Backend gl
        setlocal EnableExtensions
        powershell.exe -NoLogo -NoProfile -ExecutionPolicy Bypass -File "%~dp0scripts\Start-OnCraftPortable.ps1" -Preset "%~dp0config\forza-superbee.preset.json" %*
        set "exit_code=%ERRORLEVEL%"

        rem Keep the window open on failure so the message can be read, except in
        rem automation (the smoke test is expected to be run without interaction).
        set "PAUSE_ON_ERROR=1"
        echo %* | findstr /I /C:"-smoketest" >nul && set "PAUSE_ON_ERROR="
        if not "%exit_code%"=="0" if defined PAUSE_ON_ERROR pause
        exit /b %exit_code%
        """.trimIndent(),
    )

    /** Generic batch wrapper for any portable OnCraft app package. */
    fun appBat(
        label: String,
        launcherScript: String = "scripts/Start-OnCraftPortable.ps1",
        presetRelativePath: String? = null,
        mainClass: String,
        appLabel: String,
        clientArgs: String,
        smokeClientArgs: String,
        smokeSystemId: String,
    ): String {
        val presetArg = presetRelativePath?.let { """ -Preset "%~dp0$it"""" } ?: ""
        val args = """-MainClass "$mainClass" -AppLabel "$appLabel" -ClientArgs "$clientArgs" -SmokeClientArgs "$smokeClientArgs" -SmokeSystemId "$smokeSystemId"$presetArg %*"""
        return windowsLines(
            """
            @echo off
            rem $label
            rem Run from the extracted package. Uses bundled runtime\bin\java.exe;
            rem falls back to JDK 17+ (JAVA_HOME or PATH) only if runtime\ is absent.
            setlocal EnableExtensions
            powershell.exe -NoLogo -NoProfile -ExecutionPolicy Bypass -File "%~dp0$launcherScript" $args
            set "exit_code=%ERRORLEVEL%"
            set "PAUSE_ON_ERROR=1"
            echo %* | findstr /I /C:"-smoketest" >nul && set "PAUSE_ON_ERROR="
            if not "%exit_code%"=="0" if defined PAUSE_ON_ERROR pause
            exit /b %exit_code%
            """.trimIndent(),
        )
    }

    /** The packaged launcher script, stored as a resource so PowerShell syntax stays readable. */
    fun startScript(): String = windowsLines(loadScriptResource())

    private fun loadScriptResource(): String {
        val stream = PortableLauncher::class.java.getResourceAsStream(SCRIPT_RESOURCE)
            ?: error("Packaging resource is missing: $SCRIPT_RESOURCE")
        return stream.use { it.readBytes().toString(StandardCharsets.UTF_8) }
    }
}
