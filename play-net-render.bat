@echo off
rem One-command launcher for the host-authoritative network demo + native render client.
rem Starts :net-render-demo in --solo mode on the chosen render port, then opens the
rem existing native client. The demo maps canonical WorldSnapshots to RenderSnapshots,
rem serves them over the normal render TCP transport and accepts native vehicle input
rem (W/S/A/D/Space/R) through SET_VEHICLE_INPUT.
rem
rem Examples:
rem   play-net-render.bat
rem   play-net-render.bat -SmokeTest
rem   play-net-render.bat -Backend gl
rem   play-net-render.bat -Port 4748
setlocal EnableExtensions
powershell.exe -NoLogo -NoProfile -ExecutionPolicy Bypass -File "%~dp0scripts\Start-OnCraftNative.ps1" -NetRender %*
set "exit_code=%ERRORLEVEL%"

rem Keep the window open on failure so the message can be read, except in
rem automation (the smoke test is expected to be run without interaction).
set "PAUSE_ON_ERROR=1"
echo %* | findstr /I /C:"-smoketest" >nul && set "PAUSE_ON_ERROR="
if not "%exit_code%"=="0" if defined PAUSE_ON_ERROR pause
exit /b %exit_code%
