@echo off
title Job Prep strong lock
if not exist "%~dp0files\strong-lock.ps1" (
  echo First take the files out of the ZIP: right click on it, then "Extract All".
  echo Then open START strong lock again.
  pause
  exit /b
)
powershell -NoProfile -ExecutionPolicy Bypass -File "%~dp0files\strong-lock.ps1" start
pause
