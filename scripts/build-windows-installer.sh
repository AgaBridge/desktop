#!/usr/bin/env bash
set -euo pipefail

PROJECT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
cd "$PROJECT_DIR"

if ! command -v makensis >/dev/null 2>&1; then
    echo "Hata: makensis bulunamadi. Fedora'da: sudo dnf install mingw64-nsis"
    exit 1
fi

if [[ "${SKIP_GRADLE:-0}" != "1" ]]; then
    GRADLE_ARGS=(--no-daemon)
    if [[ "${OFFLINE:-0}" == "1" ]]; then
        GRADLE_ARGS+=(--offline)
    fi
    ./gradlew installDist "${GRADLE_ARGS[@]}"
fi

WORK_DIR="$PROJECT_DIR/build/win-installer"
STAGE_DIR="$WORK_DIR/stage"
rm -rf "$WORK_DIR"
mkdir -p "$STAGE_DIR" "$PROJECT_DIR/build/distributions"

cp -a "$PROJECT_DIR/build/install/AgaBridge/." "$STAGE_DIR/"
mkdir -p "$STAGE_DIR/scripts"
cp -a "$PROJECT_DIR/scripts/install-service.bat" "$STAGE_DIR/scripts/"
cp -a "$PROJECT_DIR/scripts/uninstall-service.bat" "$STAGE_DIR/scripts/"
if [[ -f "$PROJECT_DIR/scripts/win_media_helper.ps1" ]]; then
    cp -a "$PROJECT_DIR/scripts/win_media_helper.ps1" "$STAGE_DIR/scripts/"
fi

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
        AppLogo.writeBrandIconPng(pngPath);
        byte[] png = Files.readAllBytes(pngPath);

        ByteBuffer header = ByteBuffer.allocate(22).order(ByteOrder.LITTLE_ENDIAN);
        header.putShort((short) 0);      // reserved
        header.putShort((short) 1);      // type: ICO
        header.putShort((short) 1);      // count: 1
        header.put((byte) 0);            // width (0 = 256px)
        header.put((byte) 0);            // height (0 = 256px)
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
java -Djava.awt.headless=true -cp "$WORK_DIR:$PROJECT_DIR/build/install/AgaBridge/lib/*" IconToIco "$ICON_PNG" "$ICON_ICO"

cat << 'VBS' > "$STAGE_DIR/AgaBridge.vbs"
Set fso = CreateObject("Scripting.FileSystemObject")
Set shell = CreateObject("WScript.Shell")
baseDir = fso.GetParentFolderName(WScript.ScriptFullName)
shell.CurrentDirectory = baseDir

Dim javawPath
javawPath = ""

Function FindJavaInDir(dirPath)
    Dim candidate
    candidate = fso.BuildPath(dirPath, "bin\javaw.exe")
    If fso.FileExists(candidate) Then
        FindJavaInDir = candidate
    Else
        FindJavaInDir = ""
    End If
End Function

If fso.FileExists(baseDir & "\runtime\bin\javaw.exe") Then
    javawPath = baseDir & "\runtime\bin\javaw.exe"
End If

If javawPath = "" Then
    Dim javaHome
    javaHome = shell.ExpandEnvironmentStrings("%JAVA_HOME%")
    If javaHome <> "" And javaHome <> "%JAVA_HOME%" Then
        javawPath = FindJavaInDir(javaHome)
    End If
End If

If javawPath = "" Then
    Dim roots, root, folder, subFolder
    roots = Array("C:\Program Files\Eclipse Adoptium", "C:\Program Files\Java", "C:\Program Files\Microsoft", "C:\Program Files\Zulu", "C:\Program Files\Amazon Corretto")
    For Each root In roots
        If fso.FolderExists(root) Then
            Set folder = fso.GetFolder(root)
            For Each subFolder In folder.SubFolders
                If InStr(1, subFolder.Name, "25", vbTextCompare) > 0 Then
                    javawPath = FindJavaInDir(subFolder.Path)
                    If javawPath <> "" Then Exit For
                End If
            Next
        End If
        If javawPath <> "" Then Exit For
    Next
End If

If javawPath = "" Then
    On Error Resume Next
    Dim execObj, lineOut
    Set execObj = shell.Exec("where javaw.exe")
    If Err.Number = 0 Then
        Do While Not execObj.StdOut.AtEndOfStream
            lineOut = Trim(execObj.StdOut.ReadLine())
            If lineOut <> "" And fso.FileExists(lineOut) Then
                javawPath = lineOut
                Exit Do
            End If
        Loop
    End If
    On Error GoTo 0
End If

If javawPath = "" Then
    MsgBox "AgaBridge baslatilamadi: Sistemde Java 25 (JRE/JDK 25) bulunamadi." & vbCrLf & vbCrLf & _
           "Lutfen Java 25 kurun (ornegin: winget install EclipseAdoptium.Temurin.25.JDK) veya gomulu Java iceren setup surumunu kullanin.", _
           vbCritical, "AgaBridge"
    WScript.Quit 1
End If

Dim extraArgs, i
extraArgs = ""
For i = 0 To WScript.Arguments.Count - 1
    extraArgs = extraArgs & " """ & WScript.Arguments(i) & """"
Next

Dim cmd
cmd = """" & javawPath & """ -Dfile.encoding=UTF-8 --enable-native-access=ALL-UNNAMED --add-opens=java.desktop/sun.awt=ALL-UNNAMED --add-opens=java.desktop/sun.awt.windows=ALL-UNNAMED -cp """ & baseDir & "\lib\*"" agabridge.Main" & extraArgs
shell.Run cmd, 0, False
VBS

OUT_EXE="$PROJECT_DIR/build/distributions/AgaBridge-Lite-Setup-0.1.2.exe"
NSIS_ENV=(env LC_ALL=C)
NSIS_TMP=""
cleanup_nsis() {
    if [[ -n "$NSIS_TMP" && -d "$NSIS_TMP" ]]; then
        rm -rf "$NSIS_TMP"
    fi
}
trap cleanup_nsis EXIT

if [[ ! -f /usr/share/nsis/Stubs/zlib-x86-unicode && -f /usr/share/nsis/Stubs/zlib-amd64-unicode ]]; then
    NSIS_TMP="$(mktemp -d)"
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
