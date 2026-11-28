@echo off
rem Usage: scripts\bump-version.bat [patch^|minor^|major]
powershell -NoProfile -ExecutionPolicy Bypass -File "%~dp0bump-version.ps1" %*
pause
