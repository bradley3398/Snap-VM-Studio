@echo off
REM SPDX-License-Identifier: GPL-2.0-only
REM SnapVM Studio — Opt-in Windows 7 VMware SVGA (vm3dmp) Ultrawide CustomMode Helper
setlocal EnableExtensions

echo ===========================================================================
echo  SnapVM Studio - Windows 7 Ultrawide CustomMode Helper (Opt-In)
echo ===========================================================================
echo.
echo  This helper registers 5 phone/ultrawide 16-px aligned modes in the
echo  VMware SVGA (vm3dmp) registry key as REG_BINARY Resolution.N entries:
echo    - 1280x592   (approx. 19.5:9)
echo    - 1560x720   (19.5:9)
echo    - 1280x544   (21:9)
echo    - 1680x720   (21:9)
echo    - 2560x1080  (21:9)
echo.
echo  SAFETY CHECKLIST (REQUIRED):
echo    1. Take a VM Snapshot (Disks ^& Snapshots) before continuing.
echo    2. Original registry keys will be backed up to C:\SnapVM_Display_Backup\
echo       BEFORE any edit. The script aborts if backup fails.
echo    3. Rollback anytime with RESTORE_WIN7_DISPLAY.CMD.
echo    4. Instant host recovery if a mode ever fails to render:
echo       use "Relaunch Safe 2D Boot (-vga std)" in SnapVM Studio.
echo.

net session >nul 2>&1
if errorlevel 1 (
    echo [ERROR] Administrator privileges are required.
    echo         Right-click ADD_ULTRAWIDE_WIN7.CMD and choose "Run as administrator".
    pause
    exit /b 1
)

choice /C YN /M "Proceed with backing up vm3dmp keys and adding ultrawide modes"
if errorlevel 2 (
    echo Cancelled by user. No registry changes were made.
    exit /b 0
)

set "SCRIPT_DIR=%~dp0"
if not exist "%SCRIPT_DIR%ADD_ULTRAWIDE_WIN7.PS1" (
    echo [ERROR] Missing ADD_ULTRAWIDE_WIN7.PS1 next to this script.
    pause
    exit /b 1
)

powershell.exe -NoProfile -ExecutionPolicy Bypass -File "%SCRIPT_DIR%ADD_ULTRAWIDE_WIN7.PS1"
set "RC=%ERRORLEVEL%"
echo.
if "%RC%"=="0" (
    echo [OK] Completed. Reboot Windows 7 to see the new resolutions in Screen Resolution.
) else (
    echo [ERROR] Helper exited with code %RC%. Review messages above.
)
pause
exit /b %RC%
