@echo off
echo Syncing Windows system clock (w32time)...
net start w32time >nul 2>&1
w32tm /resync /force
exit /b %ERRORLEVEL%
