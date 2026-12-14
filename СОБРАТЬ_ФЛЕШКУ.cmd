@echo off
rem Fleshka mastera: build or update the USB stick (needs internet)
powershell.exe -NoProfile -ExecutionPolicy Bypass -File "%~dp0MASTER\Build-Stick.ps1"
