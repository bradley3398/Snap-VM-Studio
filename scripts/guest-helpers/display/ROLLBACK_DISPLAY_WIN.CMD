@echo off
setlocal
title SnapVM Studio - One-Click Display Mode Rollback
echo Restoring previous Windows display mode from %%TEMP%%\snapvm_prev_display_mode.json ...
powershell -NoProfile -ExecutionPolicy Bypass -File "%~dp0ULTRA_MODE_WIN10_11.PS1" -Rollback
if errorlevel 1 (
  echo.
  echo [WARN] Automatic rollback failed. Close this VM and use SnapVM's "Relaunch Safe 2D Boot (-vga std)".
  pause
  exit /b 1
)
echo [OK] Previous display mode restored.
pause
exit /b 0
