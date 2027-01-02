@echo off
echo Applying touch-friendly scrollbar & caption metrics for phone screens...
reg add "HKCU\Control Panel\Desktop\WindowMetrics" /v ScrollWidth /t REG_SZ /d "-375" /f
reg add "HKCU\Control Panel\Desktop\WindowMetrics" /v ScrollHeight /t REG_SZ /d "-375" /f
reg add "HKCU\Control Panel\Desktop\WindowMetrics" /v CaptionHeight /t REG_SZ /d "-390" /f
echo Done. Sign out and back in to apply touch-friendly window borders.
exit /b 0
