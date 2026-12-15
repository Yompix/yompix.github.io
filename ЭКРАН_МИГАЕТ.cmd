@echo off
rem Fleshka mastera: screen flickers - find the cause and fix it
if exist "%~dp0MASTER\Master.exe" start "" "%~dp0MASTER\Master.exe" /ekran && exit /b
powershell.exe -NoProfile -ExecutionPolicy Bypass -File "%~dp0MASTER\Ekran-Migaet.ps1"
