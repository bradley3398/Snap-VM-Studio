@echo off
set "STUDIO_EXE=C:\SnapVM\SnapVMStudio.exe"
if not exist "%STUDIO_EXE%" set "STUDIO_EXE=%~dp0..\SnapVMStudio.exe"
if not exist "%STUDIO_EXE%" set "STUDIO_EXE=%~dp0..\SnapVMStudio_x86.exe"
set /p PROMPT=Ask SnapAI: 
if "%PROMPT%"=="" exit /b 0
start "" "%STUDIO_EXE%" --ai-ask "%PROMPT%"
exit /b 0
