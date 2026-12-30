@echo off
powershell.exe -NoProfile -STA -File "%~dp0tools\windows\Stream.ps1" -Panel
if errorlevel 1 pause
