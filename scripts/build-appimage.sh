#!/usr/bin/env bash
set -euo pipefail

PROJECT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
cd "$PROJECT_DIR"

if ! command -v jpackage >/dev/null 2>&1; then
    echo "Hata: jpackage bulunamadi (JDK 25 gerekli)."
    exit 1
fi

if [[ "${SKIP_GRADLE:-0}" != "1" ]]; then
    GRADLE_ARGS=(--no-daemon)
    if [[ "${OFFLINE:-0}" == "1" ]]; then
        GRADLE_ARGS+=(--offline)
    fi
    ./gradlew installDist "${GRADLE_ARGS[@]}"
fi

STAGE_DIR="$PROJECT_DIR/build/appimage"
APP_OUT="$STAGE_DIR/jpackage-out"
APPDIR="$STAGE_DIR/AgaBridge.AppDir"
rm -rf "$STAGE_DIR"
mkdir -p "$APP_OUT" "$APPDIR/usr" "$PROJECT_DIR/build/distributions"

ICON_PNG="$STAGE_DIR/agabridge.png"

cat << 'JAVA' > "$STAGE_DIR/IconExport.java"
import agabridge.ui.AppLogo;
import java.nio.file.Path;
public class IconExport {
    public static void main(String[] args) throws Exception {
        AppLogo.writeBrandIconPng(Path.of(args[0]));
    }
}
JAVA
javac -cp "$PROJECT_DIR/build/install/AgaBridge/lib/*" "$STAGE_DIR/IconExport.java"
java -Djava.awt.headless=true -cp "$STAGE_DIR:$PROJECT_DIR/build/install/AgaBridge/lib/*" IconExport "$ICON_PNG"

INPUT_DIR="$STAGE_DIR/input"
mkdir -p "$INPUT_DIR/scripts" "$INPUT_DIR/assets"
cp -a "$PROJECT_DIR/build/install/AgaBridge/lib/." "$INPUT_DIR/"
for f in tray_helper.py bt_bridge.py install-service.sh uninstall-service.sh; do
    if [[ -f "$PROJECT_DIR/scripts/$f" ]]; then
        cp -a "$PROJECT_DIR/scripts/$f" "$INPUT_DIR/scripts/"
    fi
done
if [[ -f "$PROJECT_DIR/assets/logo.png" ]]; then
    cp -a "$PROJECT_DIR/assets/logo.png" "$INPUT_DIR/assets/"
fi

RUNTIME_ARGS=()
JAVA_BIN="$(readlink -f "$(command -v java)")"
JAVA_ROOT="$(dirname "$(dirname "$JAVA_BIN")")"
if [[ ! -d "$JAVA_ROOT/jmods" ]]; then
    RUNTIME_ARGS=(--runtime-image "$JAVA_ROOT")
fi

jpackage \
    --type app-image \
    --name AgaBridge \
    --app-version 0.1.1 \
    --input "$INPUT_DIR" \
    --main-jar AgaBridge-0.1.1.jar \
    --main-class agabridge.Main \
    --icon "$ICON_PNG" \
    --dest "$APP_OUT" \
    "${RUNTIME_ARGS[@]}" \
    --java-options "-Dfile.encoding=UTF-8" \
    --java-options "--enable-native-access=ALL-UNNAMED" \
    --java-options "--add-opens=java.desktop/sun.awt.X11=ALL-UNNAMED" \
    --java-options "--add-opens=java.desktop/sun.awt=ALL-UNNAMED"

cp -a "$APP_OUT/AgaBridge/." "$APPDIR/usr/"
mkdir -p "$APPDIR/usr/scripts" "$APPDIR/usr/assets"
for f in tray_helper.py bt_bridge.py install-service.sh uninstall-service.sh; do
    if [[ -f "$PROJECT_DIR/scripts/$f" ]]; then
        cp -a "$PROJECT_DIR/scripts/$f" "$APPDIR/usr/scripts/"
    fi
done
if [[ -f "$PROJECT_DIR/assets/logo.png" ]]; then
    cp -a "$PROJECT_DIR/assets/logo.png" "$APPDIR/usr/assets/"
fi
cp "$ICON_PNG" "$APPDIR/agabridge.png"
cp "$ICON_PNG" "$APPDIR/.DirIcon"

cat << 'DESKTOP' > "$APPDIR/agabridge.desktop"
[Desktop Entry]
Type=Application
Name=AgaBridge
Comment=Telefon ve masaustu arasinda pano, dosya, uzak fare ve oyun kolu koprusu
Exec=AgaBridge
Icon=agabridge
Categories=Utility;Network;
Terminal=false
StartupWMClass=agabridge-Main
DESKTOP

cat << 'APPRUN' > "$APPDIR/AppRun"
#!/usr/bin/env bash
HERE="$(dirname "$(readlink -f "$0")")"
cd "$HERE/usr"
exec "$HERE/usr/bin/AgaBridge" "$@"
APPRUN
chmod +x "$APPDIR/AppRun"

APPIMAGETOOL=""
for candidate in \
    "$(command -v appimagetool 2>/dev/null || true)" \
    "$HOME/.local/bin/appimagetool" \
    "$HOME/.local/bin/appimagetool-x86_64.AppImage" \
    "$HOME/Applications/appimagetool-x86_64.AppImage"; do
    if [[ -n "$candidate" && -x "$candidate" ]]; then
        APPIMAGETOOL="$candidate"
        break
    fi
done

if [[ -n "$APPIMAGETOOL" ]]; then
    OUT_APPIMAGE="$PROJECT_DIR/build/distributions/AgaBridge-x86_64.AppImage"
    ARCH=x86_64 "$APPIMAGETOOL" "$APPDIR" "$OUT_APPIMAGE"
    chmod +x "$OUT_APPIMAGE"
    echo "AppImage olusturuldu: $OUT_APPIMAGE"
else
    echo "AppDir hazirlandi: $APPDIR"
    echo "AppImage olusturmak icin appimagetool yuklu degil. Indirip tek komutta paketleyebilirsin:"
    echo "  curl -fLo ~/.local/bin/appimagetool https://github.com/AppImage/appimagetool/releases/download/continuous/appimagetool-x86_64.AppImage && chmod +x ~/.local/bin/appimagetool"
    echo "  ARCH=x86_64 ~/.local/bin/appimagetool \"$APPDIR\" \"$PROJECT_DIR/build/distributions/AgaBridge-x86_64.AppImage\""
fi
