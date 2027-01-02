@echo off
echo Opening SnapVM Android Host Share relay (10.0.2.2:18745)...
set "URL=http://10.0.2.2:18745/api/hostshare/list"
start "" "%URL%"
echo Tip: For drag-and-drop uploads/downloads, open the "Host Share" tab inside SnapVM Guest Studio.
exit /b 0
