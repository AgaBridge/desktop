@echo off
setlocal EnableExtensions

set "STARTUP_DIR=%APPDATA%\Microsoft\Windows\Start Menu\Programs\Startup"
if exist "%STARTUP_DIR%\AgaBridgeService.vbs" del /f /q "%STARTUP_DIR%\AgaBridgeService.vbs"
echo AgaBridge Windows baslangic servisi kaldirildi.
endlocal
