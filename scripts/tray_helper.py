#!/usr/bin/env python3
import json
import signal
import os
import sys
import threading
import time

from PySide6.QtCore import QObject, Signal
from PySide6.QtGui import QAction, QIcon
from PySide6.QtWidgets import QApplication, QMenu, QSystemTrayIcon


class StdinBridge(QObject):
    command_received = Signal(str)
    eof_received = Signal()


def main():
    english = os.environ.get("AGABRIDGE_LANG", "en") == "en"
    if len(sys.argv) < 2:
        sys.exit(1)

    icon_path = sys.argv[1]
    initial_tooltip = sys.argv[2] if len(sys.argv) >= 3 else "AgaBridge"

    signal.signal(signal.SIGINT, signal.SIG_DFL)

    app = QApplication(sys.argv[:1])
    app.setApplicationName("AgaBridge")
    app.setDesktopFileName("agabridge")
    app.setQuitOnLastWindowClosed(False)

    # Oturum acilisinda KDE/masaüstü sistem tepsisi hazir olana kadar kisa sure bekle.
    tray_ready = QSystemTrayIcon.isSystemTrayAvailable()
    if not tray_ready:
        for _ in range(20):
            time.sleep(0.5)
            app.processEvents()
            if QSystemTrayIcon.isSystemTrayAvailable():
                tray_ready = True
                break
    if not tray_ready:
        sys.exit(2)

    tray = QSystemTrayIcon(QIcon(icon_path), app)
    tray.setToolTip(initial_tooltip)

    app.setStyleSheet(
        "QMenu { background: #242220; color: #fff9f3; padding: 7px; border: 1px solid #48413a; }"
        "QMenu::item { padding: 7px 24px 7px 14px; border-radius: 9px; }"
        "QMenu::item:selected { background: #ffab77; color: #291a11; }"
        "QMenu::item:disabled { color: #b1a79f; }"
        "QMenu::separator { height: 1px; background: #48413a; margin: 5px; }"
    )
    menu = QMenu()
    keep_refs = []
    clipboard_refs = []

    home_action = QAction(("Home" if english else "Ana sayfa"), menu)
    home_action.triggered.connect(lambda _checked=False: print("OPEN:HOME", flush=True))
    menu.addAction(home_action)
    keep_refs.append(home_action)

    clipboard_menu = menu.addMenu(("Clipboard" if english else "Pano"))
    keep_refs.append(clipboard_menu)

    def rebuild_clipboard_menu(items):
        clipboard_menu.clear()
        clipboard_refs.clear()

        open_clip_action = QAction(("Open clipboard" if english else "Panoyu aç"), clipboard_menu)
        open_clip_action.triggered.connect(lambda _checked=False: print("OPEN:CLIPBOARD", flush=True))
        clipboard_menu.addAction(open_clip_action)
        clipboard_refs.append(open_clip_action)

        clipboard_menu.addSeparator()

        if not items:
            empty_action = QAction(("Clipboard history is empty" if english else "Pano geçmişi boş"), clipboard_menu)
            empty_action.setEnabled(False)
            clipboard_menu.addAction(empty_action)
            clipboard_refs.append(empty_action)
            return

        for idx, label in enumerate(items):
            safe_label = str(label).replace("&", "&&")
            item_action = QAction(safe_label, clipboard_menu)
            item_action.triggered.connect(
                lambda _checked=False, i=idx: print(f"COPY:{i}", flush=True)
            )
            clipboard_menu.addAction(item_action)
            clipboard_refs.append(item_action)

    rebuild_clipboard_menu([])

    page_actions = []
    other_pages = [
        ("Files", "Dosyalar", "FILES"),
        ("Notifications", "Bildirimler", "NOTIFICATIONS"),
        ("Screen mirroring", "Ekran yansıtma", "SCREEN"),
        ("Remote mouse", "Uzak fare", "MOUSE"),
        ("Gamepad", "Oyun kolu", "GAMEPAD"),
        ("Settings", "Ayarlar", "SETTINGS"),
    ]

    for en, tr, page_id in other_pages:
        action = QAction(en if english else tr, menu)
        page_actions.append((action, en, tr))
        action.triggered.connect(lambda _checked=False, p=page_id: print(f"OPEN:{p}", flush=True))
        menu.addAction(action)
        keep_refs.append(action)

    menu.addSeparator()

    exit_action = QAction(("Quit" if english else "Çıkış"), menu)

    def handle_exit(_checked=False):
        print("EXIT", flush=True)
        tray.hide()
        app.quit()

    exit_action.triggered.connect(handle_exit)
    menu.addAction(exit_action)
    keep_refs.append(exit_action)

    tray.setContextMenu(menu)

    def handle_activated(reason):
        if reason in (
            QSystemTrayIcon.ActivationReason.Trigger,
            QSystemTrayIcon.ActivationReason.DoubleClick,
        ):
            print("OPEN_CURRENT", flush=True)

    tray.activated.connect(handle_activated)
    tray.show()

    bridge = StdinBridge()

    def on_command(line):
        nonlocal english
        if line in ("LANG:tr", "LANG:en"):
            english = line == "LANG:en"
            home_action.setText("Home" if english else "Ana sayfa")
            clipboard_menu.setTitle("Clipboard" if english else "Pano")
            for action, en, tr in page_actions:
                action.setText(en if english else tr)
            exit_action.setText("Quit" if english else "Çıkış")
            # The desktop sends HISTORY_JSON immediately after changing language.
        elif line.startswith("TOOLTIP:"):
            tray.setToolTip(line[8:])
        elif line.startswith("ICON:"):
            tray.setIcon(QIcon(line[5:]))
        elif line.startswith("HISTORY_JSON:"):
            try:
                items = json.loads(line[13:])
                if isinstance(items, list):
                    rebuild_clipboard_menu(items)
            except Exception:
                pass
        elif line.startswith("NOTIFY_JSON:"):
            try:
                data = json.loads(line[12:])
                if isinstance(data, dict):
                    title = str(data.get("title", "AgaBridge"))
                    body = str(data.get("body", ""))
                    tray.showMessage(title, body, tray.icon(), 8000)
            except Exception:
                pass
        elif line == "QUIT":
            tray.hide()
            app.quit()

    def on_eof():
        tray.hide()
        app.quit()

    bridge.command_received.connect(on_command)
    bridge.eof_received.connect(on_eof)

    def stdin_loop():
        try:
            for raw in sys.stdin:
                bridge.command_received.emit(raw.rstrip("\r\n"))
        except Exception:
            pass
        bridge.eof_received.emit()

    threading.Thread(target=stdin_loop, daemon=True).start()

    print("READY", flush=True)
    sys.exit(app.exec())


if __name__ == "__main__":
    main()
