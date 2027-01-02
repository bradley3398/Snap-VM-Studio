@echo off
setlocal
set "STUDIO_EXE=C:\SnapVM\SnapVMStudio.exe"
if not exist "%STUDIO_EXE%" (
    if exist "%~dp0..\SnapVMStudio.exe" (
        mkdir C:\SnapVM 2>nul
        copy /Y "%~dp0..\SnapVMStudio.exe" "%STUDIO_EXE%" >nul
    ) else if exist "%~dp0..\SnapVMStudio_x86.exe" (
        mkdir C:\SnapVM 2>nul
        copy /Y "%~dp0..\SnapVMStudio_x86.exe" "%STUDIO_EXE%" >nul
    )
)
reg add "HKCU\Software\Classes\*\shell\SnapVMSendHost" /ve /d "Send to Android Host Share" /f >nul
reg add "HKCU\Software\Classes\*\shell\SnapVMSendHost\command" /ve /d "\"%STUDIO_EXE%\" --upload \"%%1\"" /f >nul
reg add "HKCU\Software\Classes\*\shell\SnapVMPrintPhone" /ve /d "Print on Android Phone" /f >nul
reg add "HKCU\Software\Classes\*\shell\SnapVMPrintPhone\command" /ve /d "\"%STUDIO_EXE%\" --print \"%%1\"" /f >nul
reg add "HKCU\Software\Classes\*\shell\SnapVMSaveGallery" /ve /d "Save to Android Gallery" /f >nul
reg add "HKCU\Software\Classes\*\shell\SnapVMSaveGallery\command" /ve /d "\"%STUDIO_EXE%\" --gallery \"%%1\"" /f >nul
reg add "HKCU\Software\Classes\*\shell\SnapVMAskAi" /ve /d "Ask SnapAI About This File" /f >nul
reg add "HKCU\Software\Classes\*\shell\SnapVMAskAi\command" /ve /d "\"%STUDIO_EXE%\" --ai-file \"%%1\"" /f >nul
echo Installed SnapVM Explorer context menu entries (HKCU, no reboot needed).
exit /b 0
