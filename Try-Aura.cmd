@echo off
if exist "%~dp0Windows\AuraRDP-Companion.exe" (
    start "" "%~dp0Windows\AuraRDP-Companion.exe"
    exit /b
)
powershell.exe -NoProfile -STA -File "%~dp0tools\windows\Stream.ps1" -Panel
if errorlevel 1 pause
