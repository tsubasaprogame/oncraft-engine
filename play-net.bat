@echo off
rem Headless host-authoritative loopback network demo (2 clients, 120 ticks).
call "%~dp0gradlew.bat" :net-mode:run --args="--ticks 120 --clients 2" --console=plain
exit /b %ERRORLEVEL%
