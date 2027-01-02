@echo off
title SnapVM Studio - SnapDrivers & Guest Helpers (Rural ERides)
set "ROOT=%~dp0"
echo ============================================================
echo   SnapVM Studio - SnapDrivers.iso (by Bradley Callison)
echo   Universal Windows / Linux Guest Companion Disc
echo ============================================================
echo.
if exist "%ROOT%SnapVMStudio.exe" (
    if /I "%PROCESSOR_ARCHITECTURE%"=="AMD64" (
        echo Launching SnapVM Guest Studio (64-bit)...
        start "" "%ROOT%SnapVMStudio.exe"
        goto :done
    )
    if defined PROCESSOR_ARCHITEW6432 (
        echo Launching SnapVM Guest Studio (64-bit via WOW64)...
        start "" "%ROOT%SnapVMStudio.exe"
        goto :done
    )
)
if exist "%ROOT%SnapVMStudio_x86.exe" (
    echo Launching SnapVM Guest Studio (32-bit XP/Vista/7/10)...
    start "" "%ROOT%SnapVMStudio_x86.exe"
    goto :done
)
if exist "%ROOT%AERO\SETUP_AERO.CMD" (
    echo Fallback: Running AERO\SETUP_AERO.CMD...
    call "%ROOT%AERO\SETUP_AERO.CMD"
)
:done
echo.
echo Tip: Extra utilities are located in %ROOT%TOOLS\ and %ROOT%LINUX\
exit /b 0
