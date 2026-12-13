@echo off
rem One-command launcher for the host-authoritative network demo + native render client.
rem Starts :net-render-demo in --solo mode on the chosen render port, then opens the
rem existing native client. The demo maps canonical WorldSnapshots to RenderSnapshots,
rem serves them over the normal render TCP transport and accepts native vehicle input
rem (W/S/A/D/Space/R) through SET_VEHICLE_INPUT.
rem
rem Prediction is opt-in and additive (solo host only, off by default):
rem   -Prediction                 predict the local player and reconcile against server snapshots
rem   -PredictionDelayTicks <N>   buffer server snapshots by N ticks, 0..120, implies -Prediction
rem   -InterpolationDelayTicks N  remote-player interpolation, 0..1000, implies -Prediction
rem
rem Discovery / TLS / auth are opt-in and additive (solo host only, off by default):
rem   -Announce                   broadcast this LAN room announcement every two seconds
rem   -RoomName <name>            advertised room name (requires -Announce)
rem   -Tls                        encrypt the host/client transport with JDK TLS
rem   -TlsKeystore <path>         PKCS12/JKS keystore (required with -Tls)
rem   -TlsPassword <value>        keystore and key password (required with -Tls; never printed)
rem   -TlsTruststore <path>       trusted certificates (defaults to -TlsKeystore)
rem   -TlsTrustPassword <value>   truststore password (defaults to -TlsPassword)
rem   -TlsClientAuth              host requires a client certificate (configure -TlsTruststore)
rem   -TlsServerName <name>       SNI name override for TLS clients
rem   -AuthToken <token>          shared secret sent in clientHello (works with or without -Tls)
rem
rem Examples:
rem   play-net-render.bat
rem   play-net-render.bat -SmokeTest
rem   play-net-render.bat -Backend gl
rem   play-net-render.bat -Port 4748
rem   play-net-render.bat -Prediction
rem   play-net-render.bat -Prediction -PredictionDelayTicks 3
rem   play-net-render.bat -InterpolationDelayTicks 2
rem   play-net-render.bat -Announce -RoomName "My Room"
rem   play-net-render.bat -Tls -TlsKeystore C:\certs\keystore.p12 -TlsPassword secret
rem   play-net-render.bat -AuthToken mytoken
setlocal EnableExtensions
powershell.exe -NoLogo -NoProfile -ExecutionPolicy Bypass -File "%~dp0scripts\Start-OnCraftNative.ps1" -NetRender %*
set "exit_code=%ERRORLEVEL%"

rem Keep the window open on failure so the message can be read, except in
rem automation (the smoke test is expected to be run without interaction).
set "PAUSE_ON_ERROR=1"
echo %* | findstr /I /C:"-smoketest" >nul && set "PAUSE_ON_ERROR="
if not "%exit_code%"=="0" if defined PAUSE_ON_ERROR pause
exit /b %exit_code%
