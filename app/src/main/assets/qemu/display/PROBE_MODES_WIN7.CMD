@echo off
setlocal
title SnapVM Studio - Windows 7 Display Mode Probe (Read-Only Default)
echo ========================================================================
echo  SnapVM Studio - Windows 7 Display Mode Probe (READ-ONLY by default)
echo  Recommended default: 16:9 / 16:10 + SnapVM FIT_ASPECT / STRETCH_FILL
echo  NOTE: Take a VM snapshot/backup BEFORE any manual CustomMode experiment.
echo ========================================================================
echo.
powershell -NoProfile -ExecutionPolicy Bypass -File "%~dp0PROBE_MODES_WIN7.PS1"
echo.
choice /C YN /M "Run optional temporary ultrawide CDS_TEST (15s auto-revert, no registry edits)"
if errorlevel 2 goto :done
set /p "TW=Enter test width (e.g. 1560): "
set /p "TH=Enter test height (e.g. 720): "
powershell -NoProfile -ExecutionPolicy Bypass -File "%~dp0PROBE_MODES_WIN7.PS1" -TestWidth "%TW%" -TestHeight "%TH%" -TestHz 60
:done
pause
exit /b 0
