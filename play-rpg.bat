@echo off
rem One-command launcher for the original RPG vertical slice + Rust/wgpu client.
rem Starts :rpg-demo on loopback port 4747, builds the release client if needed,
rem opens the native window with --rpg and stops the demo when the window closes.
rem
rem Controls: WASD move, mouse look, Space jump, Shift sprint,
rem LMB sword, RMB/Q spell, E interact, R reset.
rem
rem Examples:
rem   play-rpg.bat
rem   play-rpg.bat -SmokeTest
rem   play-rpg.bat -Backend gl
rem   play-rpg.bat -Port 4748
setlocal EnableExtensions
powershell.exe -NoLogo -NoProfile -ExecutionPolicy Bypass -File "%~dp0scripts\Start-OnCraftNative.ps1" -Rpg %*
set "exit_code=%ERRORLEVEL%"

rem Keep the window open on failure so the message can be read, except in
rem automation (the smoke test is expected to be run without interaction).
set "PAUSE_ON_ERROR=1"
echo %* | findstr /I /C:"-smoketest" >nul && set "PAUSE_ON_ERROR="
if not "%exit_code%"=="0" if defined PAUSE_ON_ERROR pause
exit /b %exit_code%
