@echo off
rem One-command launcher for the deterministic Jolt destruction demo + native wgpu client.
rem Starts :destruction-demo on loopback port 4747, builds the release client if needed,
rem opens the native window and stops the demo when the window closes. The assembly is
rem destroyed by a fixed 60 Hz impulse script and resets every cycle; there is no manual input.
rem
rem Examples:
rem   play-destruction.bat
rem   play-destruction.bat -SmokeTest
rem   play-destruction.bat -Backend gl
rem   play-destruction.bat -Port 4748
setlocal EnableExtensions
powershell.exe -NoLogo -NoProfile -ExecutionPolicy Bypass -File "%~dp0scripts\Start-OnCraftNative.ps1" -Destruction %*
set "exit_code=%ERRORLEVEL%"

rem Keep the window open on failure so the message can be read, except in
rem automation (the smoke test is expected to be run without interaction).
set "PAUSE_ON_ERROR=1"
echo %* | findstr /I /C:"-smoketest" >nul && set "PAUSE_ON_ERROR="
if not "%exit_code%"=="0" if defined PAUSE_ON_ERROR pause
exit /b %exit_code%
