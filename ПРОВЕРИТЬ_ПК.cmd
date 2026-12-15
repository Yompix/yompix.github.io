@echo off
rem Fleshka mastera is now one program: Fleshka-Mastera.exe. This file only switches old sticks to it.
ping -n 3 127.0.0.1 >nul
if exist "%~dp0MASTER\Fleshka-Mastera.new" copy /y "%~dp0MASTER\Fleshka-Mastera.new" "%~dp0Fleshka-Mastera.exe" >nul
if exist "%~dp0Fleshka-Mastera.exe" start "" "%~dp0Fleshka-Mastera.exe" && exit /b
powershell.exe -NoProfile -ExecutionPolicy Bypass -File "%~dp0MASTER\Uskorit-Perenesti.ps1" -Check
