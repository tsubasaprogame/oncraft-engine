@echo off
rem One-command launcher for the Jolt race demo + Rust/wgpu native chase camera.
rem Starts :race-demo on loopback port 4747, builds the release client if needed,
rem opens the native window with --race and stops the demo when the window closes.
rem
rem Examples:
rem   play-race.bat
rem   play-race.bat -SmokeTest
rem   play-race.bat -Backend gl
rem   play-race.bat -Port 4748
setlocal EnableExtensions
powershell.exe -NoLogo -NoProfile -ExecutionPolicy Bypass -File "%~dp0scripts\Start-OnCraftNative.ps1" -Race %*
set "exit_code=%ERRORLEVEL%"

rem Keep the window open on failure so the message can be read, except in
rem automation (the smoke test is expected to be run without interaction).
set "PAUSE_ON_ERROR=1"
echo %* | findstr /I /C:"-smoketest" >nul && set "PAUSE_ON_ERROR="
if not "%exit_code%"=="0" if defined PAUSE_ON_ERROR pause
exit /b %exit_code%
