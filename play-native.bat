@echo off
rem One-command launcher for the Rust/wgpu native OnCraft client.
rem Starts the Kotlin render bridge hidden, builds the release client if needed,
rem opens the native window and stops the bridge when that window closes.
rem
rem Examples:
rem   play-native.bat
rem   play-native.bat -SmokeTest
rem   play-native.bat -Backend gl
rem   play-native.bat -BridgeOnly
rem   play-native.bat -ClientOnly
setlocal EnableExtensions
powershell.exe -NoLogo -NoProfile -ExecutionPolicy Bypass -File "%~dp0scripts\Start-OnCraftNative.ps1" %*
set "exit_code=%ERRORLEVEL%"

rem Keep the window open on failure so the message can be read, except in
rem automation (the smoke test is expected to be run without interaction).
set "PAUSE_ON_ERROR=1"
echo %* | findstr /I /C:"-smoketest" >nul && set "PAUSE_ON_ERROR="
if not "%exit_code%"=="0" if defined PAUSE_ON_ERROR pause
exit /b %exit_code%
