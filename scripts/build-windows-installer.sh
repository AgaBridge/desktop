#!/usr/bin/env bash
set -euo pipefail

PROJECT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
cd "$PROJECT_DIR"

if ! command -v makensis >/dev/null 2>&1; then
    echo "Hata: makensis bulunamadi. Fedora'da: sudo dnf install mingw64-nsis"
    exit 1
fi

if [[ "${SKIP_GRADLE:-0}" != "1" ]]; then
    ./gradlew installDist --offline --no-daemon
fi

WORK_DIR="$PROJECT_DIR/build/win-installer"
STAGE_DIR="$WORK_DIR/stage"
rm -rf "$WORK_DIR"
mkdir -p "$STAGE_DIR" "$PROJECT_DIR/build/distributions"

cp -a "$PROJECT_DIR/build/install/AgaBridge/." "$STAGE_DIR/"
mkdir -p "$STAGE_DIR/scripts"
cp -a "$PROJECT_DIR/scripts/install-service.bat" "$STAGE_DIR/scripts/"
cp -a "$PROJECT_DIR/scripts/uninstall-service.bat" "$STAGE_DIR/scripts/"

ICON_PNG="$WORK_DIR/agabridge.png"
ICON_ICO="$STAGE_DIR/agabridge.ico"

cat << 'JAVA' > "$WORK_DIR/IconToIco.java"
import agabridge.ui.AppLogo;
import java.io.ByteArrayOutputStream;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.file.Files;
import java.nio.file.Path;

public class IconToIco {
    public static void main(String[] args) throws Exception {
        Path pngPath = Path.of(args[0]);
        Path icoPath = Path.of(args[1]);
        AppLogo.writeTrayIconPng(pngPath);
        byte[] png = Files.readAllBytes(pngPath);

        ByteBuffer header = ByteBuffer.allocate(22).order(ByteOrder.LITTLE_ENDIAN);
        header.putShort((short) 0);      // reserved
        header.putShort((short) 1);      // type: ICO
        header.putShort((short) 1);      // count: 1
        header.put((byte) 128);          // width
        header.put((byte) 128);          // height
        header.put((byte) 0);            // color palette
        header.put((byte) 0);            // reserved
        header.putShort((short) 1);      // color planes
        header.putShort((short) 32);     // bits per pixel
        header.putInt(png.length);       // image data size
        header.putInt(22);               // image data offset

        ByteArrayOutputStream out = new ByteArrayOutputStream(22 + png.length);
        out.write(header.array());
        out.write(png);
        Files.write(icoPath, out.toByteArray());
    }
}
JAVA

javac -cp "$PROJECT_DIR/build/install/AgaBridge/lib/*" "$WORK_DIR/IconToIco.java"
java -cp "$WORK_DIR:$PROJECT_DIR/build/install/AgaBridge/lib/*" IconToIco "$ICON_PNG" "$ICON_ICO"

cat << 'VBS' > "$STAGE_DIR/AgaBridge.vbs"
Set fso = CreateObject("Scripting.FileSystemObject")
Set shell = CreateObject("WScript.Shell")
baseDir = fso.GetParentFolderName(WScript.ScriptFullName)
shell.CurrentDirectory = baseDir
shell.Run "cmd /c """ & baseDir & "\bin\AgaBridge.bat""", 0, False
VBS

OUT_EXE="$PROJECT_DIR/build/distributions/AgaBridge-Setup-0.1.0.exe"
NSIS_ENV=(env LC_ALL=C)
if [[ ! -f /usr/share/nsis/Stubs/zlib-x86-unicode && -f /usr/share/nsis/Stubs/zlib-amd64-unicode ]]; then
    NSIS_TMP="/tmp/agabridge-nsis-root"
    rm -rf "$NSIS_TMP"
    mkdir -p "$NSIS_TMP/Stubs"
    ln -s /usr/share/nsis/Bin "$NSIS_TMP/Bin"
    ln -s /usr/share/nsis/Contrib "$NSIS_TMP/Contrib"
    ln -s /usr/share/nsis/Include "$NSIS_TMP/Include"
    ln -s /usr/share/nsis/Plugins "$NSIS_TMP/Plugins"
    ln -s /usr/share/nsis/Stubs/* "$NSIS_TMP/Stubs/"
    ln -s /usr/share/nsis/Stubs/zlib-amd64-unicode "$NSIS_TMP/Stubs/zlib-x86-unicode"
    NSIS_ENV=(env LC_ALL=C "NSISDIR=$NSIS_TMP")
fi

"${NSIS_ENV[@]}" makensis \
    -DSTAGE_DIR="$STAGE_DIR" \
    -DICON_FILE="$ICON_ICO" \
    -DOUT_EXE="$OUT_EXE" \
    "$PROJECT_DIR/scripts/installer.nsi"

ls -lh "$OUT_EXE"
echo "Windows kurulum dosyasi olusturuldu: $OUT_EXE"
