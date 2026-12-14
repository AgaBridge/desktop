@echo off
setlocal EnableExtensions

for %%I in ("%~dp0..") do set "BASE_DIR=%%~fI"
cd /d "%BASE_DIR%"

set "RUN_CMD="
if exist "%BASE_DIR%\AgaBridge.exe" (
    set "RUN_CMD=""%BASE_DIR%\AgaBridge.exe"" --minimized"
) else if exist "%BASE_DIR%\AgaBridge.vbs" (
    set "RUN_CMD=wscript.exe ""%BASE_DIR%\AgaBridge.vbs"" --minimized"
) else if exist "%BASE_DIR%\bin\AgaBridge.bat" (
    set "RUN_CMD=cmd.exe /c """"%BASE_DIR%\bin\AgaBridge.bat"" --minimized"""
) else if exist "%BASE_DIR%\gradlew.bat" (
    call "%BASE_DIR%\gradlew.bat" installDist
    if errorlevel 1 (
        echo AgaBridge derlenemedi.
        exit /b 1
    )
    set "RUN_CMD=cmd.exe /c """"%BASE_DIR%\build\install\AgaBridge\bin\AgaBridge.bat"" --minimized"""
)

if not defined RUN_CMD (
    echo AgaBridge calistirilabilir dosyasi bulunamadi.
    exit /b 1
)

reg add "HKCU\Software\Microsoft\Windows\CurrentVersion\Run" /v "AgaBridge" /t REG_SZ /d "%RUN_CMD%" /f >nul
if errorlevel 1 (
    echo Windows baslangic kaydi eklenemedi.
    exit /b 1
)

set "LEGACY_VBS=%APPDATA%\Microsoft\Windows\Start Menu\Programs\Startup\AgaBridgeService.vbs"
if exist "%LEGACY_VBS%" del /f /q "%LEGACY_VBS%" >nul 2>&1

echo AgaBridge Windows baslangicta sistem tepsisinde acilacak sekilde kuruldu.
endlocal
