#!/usr/bin/env bash
set -euo pipefail

PROJECT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
cd "$PROJECT_DIR"

if ! command -v jpackage >/dev/null 2>&1; then
    echo "Hata: jpackage bulunamadi (JDK 25 gerekli)."
    exit 1
fi

if ! command -v rpmbuild >/dev/null 2>&1; then
    echo "Hata: rpmbuild bulunamadi. Fedora'da: sudo dnf install rpm-build"
    exit 1
fi

if [[ "${SKIP_GRADLE:-0}" != "1" ]]; then
    GRADLE_ARGS=(--no-daemon)
    if [[ "${OFFLINE:-0}" == "1" ]]; then
        GRADLE_ARGS+=(--offline)
    fi
    ./gradlew installDist "${GRADLE_ARGS[@]}"
fi

STAGE_DIR="$PROJECT_DIR/build/rpm-stage"
INPUT_DIR="$STAGE_DIR/input"
rm -rf "$STAGE_DIR"
mkdir -p "$INPUT_DIR/scripts" "$INPUT_DIR/assets" "$PROJECT_DIR/build/distributions"

cp -a "$PROJECT_DIR/build/install/AgaBridge/lib/." "$INPUT_DIR/"
for f in tray_helper.py bt_bridge.py install-service.sh uninstall-service.sh; do
    if [[ -f "$PROJECT_DIR/scripts/$f" ]]; then
        cp -a "$PROJECT_DIR/scripts/$f" "$INPUT_DIR/scripts/"
    fi
done
if [[ -f "$PROJECT_DIR/assets/logo.png" ]]; then
    cp -a "$PROJECT_DIR/assets/logo.png" "$INPUT_DIR/assets/"
fi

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

RUNTIME_ARGS=()
JAVA_BIN="$(readlink -f "$(command -v java)")"
JAVA_ROOT="$(dirname "$(dirname "$JAVA_BIN")")"
if [[ ! -d "$JAVA_ROOT/jmods" ]]; then
    RUNTIME_ARGS=(--runtime-image "$JAVA_ROOT")
fi

rm -f "$PROJECT_DIR"/build/distributions/agabridge-*.rpm

jpackage \
    --type rpm \
    --name AgaBridge \
    --linux-package-name agabridge \
    --app-version 0.1.2 \
    --vendor AgaBridge \
    --description "Telefon ve masaustu arasinda pano, dosya, bildirim, ekran yansitma, uzak fare ve oyun kolu koprusu" \
    --input "$INPUT_DIR" \
    --main-jar AgaBridge-0.1.2.jar \
    --main-class agabridge.Main \
    --icon "$ICON_PNG" \
    --linux-shortcut \
    --linux-menu-group "Utility;Network;" \
    --dest "$PROJECT_DIR/build/distributions" \
    "${RUNTIME_ARGS[@]}" \
    --java-options "-Dfile.encoding=UTF-8" \
    --java-options "--enable-native-access=ALL-UNNAMED" \
    --java-options "--add-opens=java.desktop/sun.awt.X11=ALL-UNNAMED" \
    --java-options "--add-opens=java.desktop/sun.awt=ALL-UNNAMED"

ls -lh "$PROJECT_DIR"/build/distributions/agabridge-*.rpm
