@echo off
rem One-command launcher for the copyable template game + native wgpu client.
rem Starts :template-demo on loopback port 4747, builds the release client if needed,
rem opens the native window and stops the deterministic ECS simulation when the window closes.
rem The player auto-steers around a seeded pickup ring; there is no manual input.
rem
rem Examples:
rem   play-template.bat
rem   play-template.bat -SmokeTest
rem   play-template.bat -Backend gl
rem   play-template.bat -Port 4748
setlocal EnableExtensions
powershell.exe -NoLogo -NoProfile -ExecutionPolicy Bypass -File "%~dp0scripts\Start-OnCraftNative.ps1" -Template %*
set "exit_code=%ERRORLEVEL%"

rem Keep the window open on failure so the message can be read, except in
rem automation (the smoke test is expected to be run without interaction).
set "PAUSE_ON_ERROR=1"
echo %* | findstr /I /C:"-smoketest" >nul && set "PAUSE_ON_ERROR="
if not "%exit_code%"=="0" if defined PAUSE_ON_ERROR pause
exit /b %exit_code%
