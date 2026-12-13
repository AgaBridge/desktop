#!/usr/bin/env bash
set -euo pipefail

if [[ -f "$HOME/.config/autostart/agabridge.desktop" ]]; then
    rm -f "$HOME/.config/autostart/agabridge.desktop"
fi

if command -v systemctl >/dev/null 2>&1; then
    if [[ -f "$HOME/.config/systemd/user/agabridge.service" ]]; then
        systemctl --user disable --now agabridge.service 2>/dev/null || true
        rm -f "$HOME/.config/systemd/user/agabridge.service"
    fi
    systemctl --user daemon-reload 2>/dev/null || true
fi

echo "AgaBridge otomatik başlangıç ve arka plan servisi kaldırıldı."
