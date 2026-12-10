@echo off
rem Render one imported glTF/OCPK model scene without the Kotlin render bridge.
rem
rem Usage:
rem   play-model.bat <scene.json|scene.ocpk>
rem   play-model.bat <scene.json|scene.ocpk> -SmokeTest
rem   play-model.bat <scene.json|scene.ocpk> -DebugUi
rem
rem The scene must be produced by oncraft-gltf-import (JSON beside its blobs)
rem or packed with --ocpk. This launcher builds the native client if needed.
setlocal EnableExtensions

if "%~1"=="" goto :usage

set "ROOT=%~dp0"
set "SCENE=%~f1"
set ARGS=--window --width 1600 --height 900 --no-audio --model-scene "%SCENE%"
if /I "%~2"=="-SmokeTest" set ARGS=--presentation --model-scene "%SCENE%"
if /I "%~2"=="-DebugUi" set ARGS=%ARGS% --debug-ui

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
echo Usage: play-model.bat ^<scene.json^|scene.ocpk^> [-SmokeTest^|-DebugUi]
exit /b 2

:nocargo
echo cargo.exe was not found. Install Rust rustup or add the Cargo bin directory to PATH.
exit /b 1

:buildfailed
echo Native build failed.
exit /b 1
