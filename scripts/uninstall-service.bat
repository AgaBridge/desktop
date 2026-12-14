@echo off
setlocal EnableExtensions

reg delete "HKCU\Software\Microsoft\Windows\CurrentVersion\Run" /v "AgaBridge" /f >nul 2>&1
set "STARTUP_DIR=%APPDATA%\Microsoft\Windows\Start Menu\Programs\Startup"
if exist "%STARTUP_DIR%\AgaBridgeService.vbs" del /f /q "%STARTUP_DIR%\AgaBridgeService.vbs" >nul 2>&1
echo AgaBridge Windows baslangic kaydi kaldirildi.
endlocal
