@echo off
rem One-command launcher for IRON YARD * Derby Six (demolition derby) + Rust/wgpu client.
rem Starts :iron-yard-demo on loopback port 4747, builds the release client if needed,
rem opens the native window with --iron-yard and stops the host when the window closes.
rem
rem Controls: W/S/A/D or arrows drive, Space handbrake, Shift nitro, R reset,
rem P pause, Enter UI action, 1-9 pick/zone, T test/back, M sound, K camera shake.
rem Mouse: click garage buttons/categories/options, drag empty space to rotate,
rem scroll wheel cycles options. Q/E switches tuning categories; W/S options, A/D rotate.
rem
rem Examples:
rem   play-iron-yard.bat
rem   play-iron-yard.bat -SmokeTest
rem   play-iron-yard.bat -Backend gl
rem   play-iron-yard.bat -Port 4748
setlocal EnableExtensions
powershell.exe -NoLogo -NoProfile -ExecutionPolicy Bypass -File "%~dp0scripts\Start-OnCraftNative.ps1" -IronYard %*
set "exit_code=%ERRORLEVEL%"

rem Keep the window open on failure so the message can be read, except in
rem automation (the smoke test is expected to be run without interaction).
set "PAUSE_ON_ERROR=1"
echo %* | findstr /I /C:"-smoketest" >nul && set "PAUSE_ON_ERROR="
if not "%exit_code%"=="0" if defined PAUSE_ON_ERROR pause
exit /b %exit_code%
