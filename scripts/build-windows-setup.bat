@echo off
setlocal EnableExtensions

for %%I in ("%~dp0..") do set "PROJECT_DIR=%%~fI"
cd /d "%PROJECT_DIR%"

if not defined JAVA_HOME (
    for /d %%D in ("C:\Program Files\Eclipse Adoptium\jdk-25*" "C:\Program Files\Java\jdk-25*" "C:\Program Files\Microsoft\jdk-25*") do (
        if exist "%%~D\bin\jpackage.exe" set "JAVA_HOME=%%~D"
    )
)
if defined JAVA_HOME (
    set "PATH=%JAVA_HOME%\bin;%PATH%"
)

where jpackage >nul 2>&1
if errorlevel 1 (
    echo Hata: JDK 25 / jpackage bulunamadi.
    exit /b 1
)

echo [1/4] Uygulama derleniyor...
call "%PROJECT_DIR%\gradlew.bat" installDist --no-daemon
if errorlevel 1 (
    echo Hata: AgaBridge derlenemedi.
    exit /b 1
)

if exist "%PROJECT_DIR%\build\win-pkg" rmdir /s /q "%PROJECT_DIR%\build\win-pkg"
mkdir "%PROJECT_DIR%\build\win-pkg"
if not exist "%PROJECT_DIR%\build\distributions" mkdir "%PROJECT_DIR%\build\distributions"
if exist "%PROJECT_DIR%\build\distributions\AgaBridge" rmdir /s /q "%PROJECT_DIR%\build\distributions\AgaBridge"

echo [2/4] Windows uygulama ikonu olusturuluyor...
> "%PROJECT_DIR%\build\win-pkg\MakeIco.java" (
    echo import agabridge.ui.AppLogo;
    echo import java.io.ByteArrayOutputStream;
    echo import java.nio.ByteBuffer;
    echo import java.nio.ByteOrder;
    echo import java.nio.file.Files;
    echo import java.nio.file.Path;
    echo public class MakeIco {
    echo     public static void main^(String[] args^) throws Exception {
    echo         Path pngPath = Path.of^(args[0]^);
    echo         Path icoPath = Path.of^(args[1]^);
    echo         AppLogo.writeBrandIconPng^(pngPath^);
    echo         byte[] png = Files.readAllBytes^(pngPath^);
    echo         ByteBuffer hdr = ByteBuffer.allocate^(22^).order^(ByteOrder.LITTLE_ENDIAN^);
    echo         hdr.putShort^(^(short^) 0^);
    echo         hdr.putShort^(^(short^) 1^);
    echo         hdr.putShort^(^(short^) 1^);
    echo         hdr.put^(^(byte^) 0^);
    echo         hdr.put^(^(byte^) 0^);
    echo         hdr.put^(^(byte^) 0^);
    echo         hdr.put^(^(byte^) 0^);
    echo         hdr.putShort^(^(short^) 1^);
    echo         hdr.putShort^(^(short^) 32^);
    echo         hdr.putInt^(png.length^);
    echo         hdr.putInt^(22^);
    echo         ByteArrayOutputStream out = new ByteArrayOutputStream^(22 + png.length^);
    echo         out.write^(hdr.array^(^)^);
    echo         out.write^(png^);
    echo         Files.write^(icoPath, out.toByteArray^(^)^);
    echo     }
    echo }
)

javac -encoding UTF-8 -cp "%PROJECT_DIR%\build\install\AgaBridge\lib\*" "%PROJECT_DIR%\build\win-pkg\MakeIco.java"
if errorlevel 1 (
    echo Hata: Ikon uretici derlenemedi.
    exit /b 1
)
java -cp "%PROJECT_DIR%\build\win-pkg;%PROJECT_DIR%\build\install\AgaBridge\lib\*" MakeIco "%PROJECT_DIR%\build\win-pkg\agabridge.png" "%PROJECT_DIR%\build\win-pkg\agabridge.ico"
if errorlevel 1 (
    echo Hata: agabridge.ico olusturulamadi.
    exit /b 1
)

echo [3/4] Gomulu Java 25 ile Windows uygulama imaji paketleniyor...
jpackage ^
    --type app-image ^
    --name AgaBridge ^
    --app-version 0.1.1 ^
    --vendor AgaBridge ^
    --icon "%PROJECT_DIR%\build\win-pkg\agabridge.ico" ^
    --input "%PROJECT_DIR%\build\install\AgaBridge\lib" ^
    --main-jar AgaBridge-0.1.1.jar ^
    --main-class agabridge.Main ^
    --dest "%PROJECT_DIR%\build\distributions" ^
    --java-options "-Dfile.encoding=UTF-8" ^
    --java-options "--enable-native-access=ALL-UNNAMED" ^
    --java-options "--add-opens=java.desktop/sun.awt=ALL-UNNAMED" ^
    --java-options "--add-opens=java.desktop/sun.awt.windows=ALL-UNNAMED"
if errorlevel 1 (
    echo Hata: jpackage app-image basarisiz oldu.
    exit /b 1
)

if not exist "%PROJECT_DIR%\build\distributions\AgaBridge\scripts" mkdir "%PROJECT_DIR%\build\distributions\AgaBridge\scripts"
copy /y "%PROJECT_DIR%\scripts\install-service.bat" "%PROJECT_DIR%\build\distributions\AgaBridge\scripts\" >nul
copy /y "%PROJECT_DIR%\scripts\uninstall-service.bat" "%PROJECT_DIR%\build\distributions\AgaBridge\scripts\" >nul
if exist "%PROJECT_DIR%\scripts\win_media_helper.ps1" copy /y "%PROJECT_DIR%\scripts\win_media_helper.ps1" "%PROJECT_DIR%\build\distributions\AgaBridge\scripts\" >nul
if exist "%PROJECT_DIR%\assets" (
    xcopy /e /i /y "%PROJECT_DIR%\assets" "%PROJECT_DIR%\build\distributions\AgaBridge\assets\" >nul
)

set "ISCC_EXE="
for %%P in (
    "%LOCALAPPDATA%\Programs\Inno Setup 6\ISCC.exe"
    "C:\Program Files (x86)\Inno Setup 6\ISCC.exe"
    "C:\Program Files\Inno Setup 6\ISCC.exe"
) do (
    if exist "%%~P" set "ISCC_EXE=%%~P"
)
if not defined ISCC_EXE (
    for /f "delims=" %%I in ('where ISCC.exe 2^>nul') do set "ISCC_EXE=%%I"
)

if not defined ISCC_EXE (
    echo Hata: Inno Setup 6 ^(ISCC.exe^) bulunamadi.
    echo Kurmak icin: winget install --id JRSoftware.InnoSetup -e
    exit /b 1
)

echo [4/4] Yuklenebilir kurulum dosyasi ^(Setup .exe^) olusturuluyor...
"%ISCC_EXE%" ^
    "/DAppImageDir=%PROJECT_DIR%\build\distributions\AgaBridge" ^
    "/DIconFile=%PROJECT_DIR%\build\win-pkg\agabridge.ico" ^
    "/DOutputDir=%PROJECT_DIR%\build\distributions" ^
    "%PROJECT_DIR%\scripts\installer.iss"
if errorlevel 1 (
    echo Hata: Setup .exe olusturulamadi.
    exit /b 1
)

echo.
echo HAZIR KURULUM DOSYASI: %PROJECT_DIR%\build\distributions\AgaBridge-Setup-0.1.1.exe
endlocal
