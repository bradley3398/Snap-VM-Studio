@echo off
set "OUT=%USERPROFILE%\Desktop\SnapVM_Rescue_Report.txt"
echo SnapVM Rescue Diagnostic Report > "%OUT%"
echo Generated: %DATE% %TIME% >> "%OUT%"
echo OS: >> "%OUT%"
ver >> "%OUT%"
echo --- Display & Network --- >> "%OUT%"
ipconfig /all >> "%OUT%" 2>&1
echo --- Disk --- >> "%OUT%"
wmic logicaldisk get caption,freespace,size >> "%OUT%" 2>&1
echo --- Unsigned/Problem Drivers (PnP) --- >> "%OUT%"
pnputil -e >> "%OUT%" 2>&1
echo Saved rescue report to %OUT%
notepad "%OUT%"
exit /b 0
