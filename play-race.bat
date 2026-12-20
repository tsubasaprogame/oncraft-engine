@echo off
rem One-command launcher for the Jolt race demo + Rust/wgpu native chase camera.
rem Starts :race-demo on loopback port 4747, builds the release client if needed,
rem opens the native window with --race and stops the demo when the window closes.
rem
rem Examples:
rem   play-race.bat
rem   play-race.bat -SmokeTest
rem   play-race.bat -Backend gl
rem   play-race.bat -Sky space
rem   play-race.bat -Port 4748
rem
rem Optional local truck models (native --model truck_body=... / truck_wheel=...):
rem   play-race.bat -TruckBody "C:\local\truck_body.ocpk" -TruckWheel "C:\local\truck_wheel.ocpk"
rem   play-race.bat -TruckBody "C:\local\body.glb" -TruckWheelFront "C:\local\wheel_front.glb" -TruckWheelRear "C:\local\wheel_rear.glb"
rem Optional left/right wheel models and local-only manifest (host --truck-manifest):
rem   play-race.bat -TruckBody "C:\local\body.ocpk" -TruckWheelFront "C:\local\wheel_front_left.ocpk" -TruckWheelFrontRight "C:\local\wheel_front_right.ocpk" -TruckWheelRear "C:\local\wheel_rear_left.ocpk" -TruckWheelRearRight "C:\local\wheel_rear_right.ocpk" -TruckManifest "C:\local\truck_manifest.json"
rem   play-race.bat -TruckBody "C:\local\body.glb" -TruckWheel "C:\local\wheel.glb" -TruckManifest "C:\local\truck_manifest.json"
rem Optional local world environment (native --model world=... / host --world-manifest):
rem   play-race.bat -WorldModel "C:\local\world.ocpk" -WorldPosition "0,0.26,-30"
rem   play-race.bat -WorldManifest "C:\local\world_manifest.json" -WorldPosition "0,0.26,-30" -WorldYaw 0 -WorldScale 1
rem Optional local-only oncraft.race-track v1 package (terrain heightmap, start pose,
rem ordered checkpoints; sibling world.glb auto-registered as the world model):
rem   play-race.bat -Track "C:\local\Aln1\track.json"
rem   play-race.bat -Track "C:\local\Aln1\track.json" -Skinned
rem Bundled original car packages via oncraft.race-car v1 (livery/health select the body stage):
rem   play-race.bat -TruckCar "race-assets\cars\derby_banger\derby_banger.race-car.json"
rem   play-race.bat -TruckCar "race-assets\cars\derby_banger\derby_banger.race-car.json" -TruckLivery midnight_wrecker -TruckHealth 0.3
rem   play-race.bat -TruckCar "race-assets\cars\vandal_coupe\vandal_coupe.race-car.json" -TruckLivery toxic_fury
setlocal EnableExtensions
powershell.exe -NoLogo -NoProfile -ExecutionPolicy Bypass -File "%~dp0scripts\Start-OnCraftNative.ps1" -Race %*
set "exit_code=%ERRORLEVEL%"

rem Keep the window open on failure so the message can be read, except in
rem automation (the smoke test is expected to be run without interaction).
set "PAUSE_ON_ERROR=1"
echo %* | findstr /I /C:"-smoketest" >nul && set "PAUSE_ON_ERROR="
if not "%exit_code%"=="0" if defined PAUSE_ON_ERROR pause
exit /b %exit_code%
