@echo off
rem Fleshka mastera: check this PC and show what to fix
powershell.exe -NoProfile -ExecutionPolicy Bypass -File "%~dp0MASTER\Uskorit-Perenesti.ps1" -Check
