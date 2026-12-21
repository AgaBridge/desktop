#!/usr/bin/env bash
set -euo pipefail

BASE_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
cd "$BASE_DIR"

# Eski gorunmez systemd arka plan servisi varsa temizce durdur ve kaldir.
if command -v systemctl >/dev/null 2>&1; then
    if [[ -f "$HOME/.config/systemd/user/agabridge.service" ]]; then
        systemctl --user disable --now agabridge.service 2>/dev/null || true
        rm -f "$HOME/.config/systemd/user/agabridge.service"
        systemctl --user daemon-reload 2>/dev/null || true
    fi
fi

if [[ -n "${APPIMAGE:-}" && -x "$APPIMAGE" ]]; then
    EXEC_BIN="$APPIMAGE"
    WORK_DIR="$(dirname "$APPIMAGE")"
elif [[ -x "$BASE_DIR/bin/AgaBridge" ]]; then
    EXEC_BIN="$BASE_DIR/bin/AgaBridge"
    WORK_DIR="$BASE_DIR"
elif [[ -x "$BASE_DIR/../../bin/AgaBridge" ]]; then
    EXEC_BIN="$(readlink -f "$BASE_DIR/../../bin/AgaBridge")"
    WORK_DIR="$(dirname "$(dirname "$EXEC_BIN")")"
elif [[ -x "/opt/agabridge/bin/AgaBridge" ]]; then
    EXEC_BIN="/opt/agabridge/bin/AgaBridge"
    WORK_DIR="/opt/agabridge"
else
    ./gradlew installDist
    EXEC_BIN="$BASE_DIR/build/install/AgaBridge/bin/AgaBridge"
    WORK_DIR="$BASE_DIR"
fi

ICON_PATH="$BASE_DIR/assets/logo.png"
ACCENT=PEACH
if [[ -f "$HOME/.agabridge/accent" ]]; then
    ACCENT="$(cat "$HOME/.agabridge/accent")"
fi
case "$ACCENT" in
    PEACH|VIOLET|MINT|BLUE)
        BRAND_ICON="$HOME/.agabridge/agabridge-${ACCENT,,}.png"
        if [[ -f "$BRAND_ICON" ]]; then ICON_PATH="$BRAND_ICON"; fi
        ;;
esac
if [[ ! -f "$ICON_PATH" ]]; then
    ICON_PATH="agabridge"
fi

AUTOSTART_DIR="$HOME/.config/autostart"
mkdir -p "$AUTOSTART_DIR"

cat << EOF > "$AUTOSTART_DIR/agabridge.desktop"
[Desktop Entry]
Type=Application
Name=AgaBridge
Comment=Telefon ve masaüstü arasında pano, dosya ve uzaktan kontrol köprüsü
Exec="$EXEC_BIN" --minimized
Path=$WORK_DIR
Icon=$ICON_PATH
Terminal=false
X-GNOME-Autostart-enabled=true
StartupNotify=false
EOF

echo "AgaBridge başlangıçta sistem tepsisinde açılacak şekilde kuruldu."
