@echo off
rem Opt-in GPU skinning slice: Jolt race demo + one animated two-bone BAR.
rem Sets -Doncraft.race.skinned=true on the race demo and runs the same native
rem client/transport as play-race.bat. Normal race mode is unchanged.
rem
rem Examples:
rem   play-skinned.bat
rem   play-skinned.bat -SmokeTest
rem   play-skinned.bat -Backend gl
rem   play-skinned.bat -Port 4748
setlocal EnableExtensions
powershell.exe -NoLogo -NoProfile -ExecutionPolicy Bypass -File "%~dp0scripts\Start-OnCraftNative.ps1" -Race -Skinned %*
set "exit_code=%ERRORLEVEL%"

rem Keep the window open on failure so the message can be read, except in
rem automation (the smoke test is expected to be run without interaction).
set "PAUSE_ON_ERROR=1"
echo %* | findstr /I /C:"-smoketest" >nul && set "PAUSE_ON_ERROR="
if not "%exit_code%"=="0" if defined PAUSE_ON_ERROR pause
exit /b %exit_code%
