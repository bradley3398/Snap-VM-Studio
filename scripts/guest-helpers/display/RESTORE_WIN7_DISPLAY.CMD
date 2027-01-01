@echo off
REM SPDX-License-Identifier: GPL-2.0-only
REM SnapVM Studio — One-click Windows 7 Display Registry Rollback
setlocal EnableExtensions

set "BACKUP_DIR=C:\SnapVM_Display_Backup"

echo ===========================================================================
echo  SnapVM Studio - Restore Windows 7 Display Registry Backup
echo ===========================================================================
echo.

net session >nul 2>&1
if errorlevel 1 (
    echo [ERROR] Administrator privileges are required.
    echo         Right-click RESTORE_WIN7_DISPLAY.CMD and choose "Run as administrator".
    pause
    exit /b 1
)

if not exist "%BACKUP_DIR%" (
    echo [ERROR] Backup directory not found: %BACKUP_DIR%
    echo         If Windows 7 fails to display, use SnapVM Studio's
    echo         "Relaunch Safe 2D Boot (-vga std)" for instant recovery.
    pause
    exit /b 2
)

set "FOUND=0"
set "FAILED=0"

for %%F in ("%BACKUP_DIR%\*.reg") do (
    set "FOUND=1"
    echo [RESTORE] Importing %%~fF ...
    reg.exe import "%%~fF"
    if errorlevel 1 (
        echo [ERROR] Failed to import %%~fF ^(exit=%ERRORLEVEL%^)
        set "FAILED=1"
    ) else (
        echo [OK] Imported %%~nxF
    )
)

echo.
if "%FOUND%"=="0" (
    echo [ERROR] No .reg backup files found in %BACKUP_DIR%.
    echo         Use "Relaunch Safe 2D Boot (-vga std)" in SnapVM Studio if needed.
    pause
    exit /b 3
)

if "%FAILED%"=="1" (
    echo [ERROR] One or more registry backups failed to import.
    echo         Use "Relaunch Safe 2D Boot (-vga std)" in SnapVM Studio if needed.
    pause
    exit /b 4
)

echo [OK] Original Windows 7 vm3dmp display registry keys restored from %BACKUP_DIR%.
echo      Reboot Windows 7 to apply the restored display mode list.
echo      (Tip: "Relaunch Safe 2D Boot (-vga std)" in SnapVM Studio is always available.)
pause
exit /b 0
