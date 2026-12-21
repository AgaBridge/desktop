@echo off
setlocal EnableExtensions

for %%I in ("%~dp0..") do set "PROJECT_DIR=%%~fI"
cd /d "%PROJECT_DIR%"

call "%PROJECT_DIR%\gradlew.bat" installDist
if errorlevel 1 (
    echo AgaBridge derlenemedi.
    exit /b 1
)

if exist "%PROJECT_DIR%\build\win-pkg" rmdir /s /q "%PROJECT_DIR%\build\win-pkg"
mkdir "%PROJECT_DIR%\build\win-pkg"
if not exist "%PROJECT_DIR%\build\distributions" mkdir "%PROJECT_DIR%\build\distributions"
if exist "%PROJECT_DIR%\build\distributions\AgaBridge" rmdir /s /q "%PROJECT_DIR%\build\distributions\AgaBridge"

jpackage ^
    --type app-image ^
    --name AgaBridge ^
    --app-version 0.1.2 ^
    --input "%PROJECT_DIR%\build\install\AgaBridge\lib" ^
    --main-jar AgaBridge-0.1.2.jar ^
    --main-class agabridge.Main ^
    --dest "%PROJECT_DIR%\build\distributions" ^
    --java-options "-Dfile.encoding=UTF-8" ^
    --java-options "--enable-native-access=ALL-UNNAMED" ^
    --java-options "--add-opens=java.desktop/sun.awt=ALL-UNNAMED" ^
    --java-options "--add-opens=java.desktop/sun.awt.windows=ALL-UNNAMED"

if not exist "%PROJECT_DIR%\build\distributions\AgaBridge\scripts" mkdir "%PROJECT_DIR%\build\distributions\AgaBridge\scripts"
copy /y "%PROJECT_DIR%\scripts\install-service.bat" "%PROJECT_DIR%\build\distributions\AgaBridge\scripts\" >nul
copy /y "%PROJECT_DIR%\scripts\uninstall-service.bat" "%PROJECT_DIR%\build\distributions\AgaBridge\scripts\" >nul
if exist "%PROJECT_DIR%\scripts\win_media_helper.ps1" copy /y "%PROJECT_DIR%\scripts\win_media_helper.ps1" "%PROJECT_DIR%\build\distributions\AgaBridge\scripts\" >nul
if exist "%PROJECT_DIR%\assets" (
    xcopy /e /i /y "%PROJECT_DIR%\assets" "%PROJECT_DIR%\build\distributions\AgaBridge\assets\" >nul
)

echo Hazir Windows uygulama klasoru: %PROJECT_DIR%\build\distributions\AgaBridge
echo Kurulum (.exe) uretmek icin WiX Toolset kurup --type exe ile calistirabilirsiniz.
endlocal
