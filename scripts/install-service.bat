@echo off
setlocal EnableExtensions

for %%I in ("%~dp0..") do set "BASE_DIR=%%~fI"
cd /d "%BASE_DIR%"

if exist "%BASE_DIR%\bin\AgaBridge.bat" (
    set "TARGET_BAT=%BASE_DIR%\bin\AgaBridge.bat"
) else (
    call "%BASE_DIR%\gradlew.bat" installDist
    if errorlevel 1 (
        echo AgaBridge derlenemedi.
        exit /b 1
    )
    set "TARGET_BAT=%BASE_DIR%\build\install\AgaBridge\bin\AgaBridge.bat"
)

set "STARTUP_DIR=%APPDATA%\Microsoft\Windows\Start Menu\Programs\Startup"
if not exist "%STARTUP_DIR%" mkdir "%STARTUP_DIR%"
set "VBS_FILE=%STARTUP_DIR%\AgaBridgeService.vbs"

(
    echo Set WshShell = CreateObject^("WScript.Shell"^)
    echo WshShell.Run "cmd /c ""%TARGET_BAT%"" --minimized", 0, False
) > "%VBS_FILE%"

echo AgaBridge Windows baslangicta sistem tepsisinde acilacak sekilde kuruldu.
endlocal
