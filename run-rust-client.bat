@echo off
rem One-click launch of the Rust + wgpu native client.
rem Starts the Kotlin render bridge near Earth (with a real combat stand NPC),
rem waits for port 4747, opens the native window and stops the bridge it started.
rem Extra arguments are passed to oncraft-native, e.g.:
rem   run-rust-client.bat --no-audio
rem The client defaults to --backend gl because D3D12 is forbidden on this host.
setlocal EnableExtensions
cd /d "%~dp0"

set "CLIENT=render-client-rs\target\release\oncraft-native.exe"
set "STARTED_BRIDGE=0"
set "CLIENT_EXIT=2"

netstat -ano | findstr /R /C:"127.0.0.1:4747 .*LISTENING" >nul
if not errorlevel 1 (
    echo Using the bridge already listening on 127.0.0.1:4747.
    goto :launch_client
)

echo Starting OnCraft render bridge near Earth...
start "OnCraft bridge" cmd /c "gradlew.bat :render-bridge:run -Doncraft.render.startNear=earth -Doncraft.render.startNearClearance=8 -Doncraft.render.combatStand=true --console=plain"
set "STARTED_BRIDGE=1"

echo Waiting for 127.0.0.1:4747 ...
powershell -NoProfile -Command "$deadline=(Get-Date).AddSeconds(180); while((Get-Date) -lt $deadline){ try { $c=New-Object Net.Sockets.TcpClient; $c.Connect('127.0.0.1',4747); $c.Close(); exit 0 } catch { Start-Sleep -Milliseconds 500 } }; exit 1"
if errorlevel 1 (
    echo.
    echo Bridge did not open port 4747. See the "OnCraft bridge" console for the error.
    goto :cleanup
)

:launch_client
if "%ONCRAFT_LAUNCHER_DRY_RUN%"=="1" (
    echo Dry run: bridge is ready, the window was not started.
    set "CLIENT_EXIT=0"
    goto :cleanup
)
echo Building the release client so the window matches the current sources...
pushd render-client-rs
cargo build --release -p oncraft-native
popd
if errorlevel 1 goto :cleanup

echo Starting the native window. Close it to stop the client.
set "BACKEND=--backend gl"
echo %* | findstr /C:"--backend" >nul && set "BACKEND="
if defined BACKEND echo Defaulting to OpenGL after the dxgmms2.sys crash; pass --backend dx12 explicitly to override.
"%CLIENT%" --window %BACKEND% %*
set "CLIENT_EXIT=%ERRORLEVEL%"

:cleanup
if "%STARTED_BRIDGE%"=="1" (
    for /f "tokens=5" %%p in ('netstat -ano ^| findstr /R /C:"127.0.0.1:4747 .*LISTENING"') do (
        taskkill /PID %%p /F >nul 2>&1
    )
)
if not "%CLIENT_EXIT%"=="0" pause
exit /b %CLIENT_EXIT%
