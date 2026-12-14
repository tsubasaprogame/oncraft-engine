@echo off
rem Thin wrapper: run dist.ps1 with the same arguments in PowerShell 7.
pwsh -NoProfile -File "%~dp0dist.ps1" %*
exit /b %ERRORLEVEL%