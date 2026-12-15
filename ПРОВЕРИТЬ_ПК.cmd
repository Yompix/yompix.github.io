@echo off
rem Fleshka mastera: check this PC and show what to fix
if exist "%~dp0MASTER\Master.exe" start "" "%~dp0MASTER\Master.exe" && exit /b
powershell.exe -NoProfile -ExecutionPolicy Bypass -File "%~dp0MASTER\Uskorit-Perenesti.ps1" -Check
