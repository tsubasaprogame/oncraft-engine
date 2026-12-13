@echo off
rem Render one imported glTF/GLB/OCPK model scene without the Kotlin render bridge.
rem
rem Usage:
rem   play-model.bat <scene.glb|scene.gltf|scene.json|scene.ocpk> [options]
rem
rem Options:
rem   -SmokeTest        headless validate/report (no GPU window)
rem   -DebugUi          open the egui inspector (window mode only)
rem   -Clip <name|N>    start on this animation clip (or `none` for bind pose)
rem   -Attach <bone>=<file>  attach a model to a skeleton node; repeatable
rem   -Ui <file>        v1 UI document rendered over the scene
rem   -Screen <id>      screen inside the UI document
rem   -Materials <file> material override JSON applied at load time
rem   -Export <file>    save target for the scene editor (Ctrl+S in the window)
rem   -Bake <file>      write a standalone baked scene (.json or .ocpk) and exit
rem   -IgnoreHash       open an edit even when the base asset hash changed
rem
rem In the window: LMB select; 1/2/3 switch translate/rotate/scale;
rem drag a colored axis or ring to move/rotate/scale the draw;
rem arrows nudge X/Z, PageUp/PageDown nudge Y (Shift x10, Alt x0.1);
rem F focuses, Home resets, Ctrl+S saves edits, RMB orbits, MMB pans, wheel zooms.
rem A raw .glb/.gltf is imported in memory; cooked JSON/OCPK stays the fast path.
rem The launcher builds the native client if needed.
rem
rem Animation demo (multi-clip fixture + clickable UI panel):
rem   play-model.bat render-client-rs\fixtures\model-scene\multi-clip-hero.glb ^
rem     -Ui render-client-rs\fixtures\ui\animation-demo.json -Clip jump
rem In the window the panel switches clips/loop/speed by click; keys
rem [ and ] switch clips, Space pauses, R restarts.
rem
rem Game HUD demo (scene stats, live camera distance, mouse actions):
rem   play-model.bat render-client-rs\fixtures\model-scene\multi-clip-hero.glb ^
rem     -Ui render-client-rs\fixtures\ui\game-hud-demo.json ^
rem     -Materials render-client-rs\fixtures\model-scene\animation-demo.materials.json
rem The HUD shows scene/camera state, Frame/Reset/Focus the camera by
rem click and drives clip playback; it needs no selection.
setlocal EnableExtensions EnableDelayedExpansion

if "%~1"=="" goto :usage

set "ROOT=%~dp0"
set "SCENE="
set "CLIP="
set "ATTACH="
set "UI="
set "SCREEN="
set "MATERIALS="
set "EXPORT="
set "BAKE="
set "IGNOREHASH=0"
set "SMOKE=0"
set "DEBUG=0"

:parse
if "%~1"=="" goto :run
if /I "%~1"=="-SmokeTest" (
    set "SMOKE=1"
    goto :next
)
if /I "%~1"=="-DebugUi" (
    set "DEBUG=1"
    goto :next
)
if /I "%~1"=="-Clip" (
    set "CLIP=%~2"
    shift
    goto :next
)
if /I "%~1"=="-Attach" (
    set "ATTACH=!ATTACH! --attach "%~2""
    shift
    goto :next
)
if /I "%~1"=="-Ui" (
    set "UI=%~2"
    shift
    goto :next
)
if /I "%~1"=="-Screen" (
    set "SCREEN=%~2"
    shift
    goto :next
)
if /I "%~1"=="-Materials" (
    set "MATERIALS=%~2"
    shift
    goto :next
)
if /I "%~1"=="-Export" (
    set "EXPORT=%~2"
    shift
    goto :next
)
if /I "%~1"=="-Bake" (
    set "BAKE=%~2"
    shift
    goto :next
)
if /I "%~1"=="-IgnoreHash" (
    set "IGNOREHASH=1"
    goto :next
)
if not defined SCENE (
    set "SCENE=%~f1"
    goto :next
)
echo Unknown option: %~1
goto :usage

:next
shift
goto :parse

:run
if not defined SCENE goto :usage
if defined BAKE (
    set "ARGS=--model-scene "%SCENE%" --bake-scene "%BAKE%""
) else if "%SMOKE%"=="1" (
    set "ARGS=--presentation --model-scene "%SCENE%""
) else (
    set "ARGS=--window --width 1600 --height 900 --no-audio --model-scene "%SCENE%""
)
if "%IGNOREHASH%"=="1" set ARGS=!ARGS! --ignore-scene-hash
if not defined BAKE if defined CLIP set ARGS=!ARGS! --model-clip "!CLIP!"
if not defined BAKE if defined ATTACH set ARGS=!ARGS! !ATTACH!
if not defined BAKE if defined MATERIALS set ARGS=!ARGS! --material-overrides "!MATERIALS!"
if not defined BAKE if "%SMOKE%"=="0" if defined UI set ARGS=!ARGS! --ui-document "!UI!"
if not defined BAKE if "%SMOKE%"=="0" if defined SCREEN set ARGS=!ARGS! --ui-screen "!SCREEN!"
if not defined BAKE if "%SMOKE%"=="0" if defined EXPORT set ARGS=!ARGS! --export-scene "!EXPORT!"
if not defined BAKE if "%DEBUG%"=="1" if "%SMOKE%"=="0" set ARGS=!ARGS! --debug-ui

set "MANIFEST=%ROOT%render-client-rs\Cargo.toml"
set "EXE=%ROOT%render-client-rs\target\release\oncraft-native.exe"

where cargo.exe >nul 2>nul
if errorlevel 1 goto :nocargo

echo Building the native client in release...
cargo build --manifest-path "%MANIFEST%" -p oncraft-native --release
if errorlevel 1 goto :buildfailed

"%EXE%" %ARGS%
exit /b %ERRORLEVEL%

:usage
echo Usage: play-model.bat ^<scene.glb^|scene.gltf^|scene.json^|scene.ocpk^> [options]
echo   -SmokeTest              headless validate/report
echo   -DebugUi                egui inspector (window mode)
echo   -Clip ^<name^|N^|none^>     startup animation clip
echo   -Attach ^<bone^>=^<file^>     attach a model to a skeleton node; repeatable
echo   -Ui ^<file^>               v1 UI document
echo   -Screen ^<id^>             screen inside the UI document
echo   -Materials ^<file^>        material override JSON
echo   -Export ^<file^>           save target for Ctrl+S scene edits
echo   -Bake ^<file^>             write a standalone baked scene (.json or .ocpk)
echo   -IgnoreHash               load an edit even if the base asset changed
exit /b 2

:nocargo
echo cargo.exe was not found. Install Rust rustup or add the Cargo bin directory to PATH.
exit /b 1

:buildfailed
echo Native build failed.
exit /b 1
