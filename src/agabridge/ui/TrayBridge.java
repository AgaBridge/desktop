package agabridge.ui;

import agabridge.model.ClipboardItem;
import java.awt.BorderLayout;
import java.awt.Color;
import java.awt.Component;
import java.awt.Cursor;
import java.awt.Dimension;
import java.awt.Graphics;
import java.awt.Graphics2D;
import java.awt.GraphicsConfiguration;
import java.awt.GraphicsDevice;
import java.awt.GraphicsEnvironment;
import java.awt.Image;
import java.awt.Insets;
import java.awt.Menu;
import java.awt.MenuItem;
import java.awt.MouseInfo;
import java.awt.Point;
import java.awt.PointerInfo;
import java.awt.PopupMenu;
import java.awt.Rectangle;
import java.awt.RenderingHints;
import java.awt.SystemTray;
import java.awt.Toolkit;
import java.awt.TrayIcon;
import java.awt.event.KeyEvent;
import java.awt.event.MouseAdapter;
import java.awt.event.MouseEvent;
import java.awt.event.WindowAdapter;
import java.awt.event.WindowEvent;
import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.io.OutputStreamWriter;
import java.io.PrintWriter;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Consumer;
import java.util.function.IntConsumer;
import javax.swing.BorderFactory;
import javax.swing.BoxLayout;
import javax.swing.JComponent;
import javax.swing.JDialog;
import javax.swing.JLabel;
import javax.swing.JPanel;
import javax.swing.KeyStroke;
import javax.swing.SwingUtilities;
import javax.swing.border.EmptyBorder;

/**
 * Linux KDE/Wayland uzerinde native StatusNotifierItem (PySide6) ve diger ortamlarda AWT SystemTray koprusu.
 */
public final class TrayBridge {
    private static final int MAX_TRAY_HISTORY_ITEMS = 15;
    private static final int MAX_PREVIEW_CHARS = 48;

    private static final String EMBEDDED_HELPER = """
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
                            bridge.command_received.emit(raw.rstrip("\\r\\n"))
                    except Exception:
                        pass
                    bridge.eof_received.emit()

                threading.Thread(target=stdin_loop, daemon=True).start()

                print("READY", flush=True)
                sys.exit(app.exec())


            if __name__ == "__main__":
                main()
            """;

    private final Consumer<String> onOpenPage;
    private final IntConsumer onCopyClipboardItem;
    private final Consumer<String> onCopyClipboardText;
    private final Runnable onExitRequested;

    private Process nativeProcess;
    private PrintWriter nativeWriter;
    private TrayIcon awtTrayIcon;
    private Menu awtClipboardMenu;
    private DarkTrayPopup darkTrayPopup;
    private volatile List<ClipboardItem> latestHistory = Collections.emptyList();
    private volatile boolean latestConnected = false;
    private volatile String latestStatusText = Lang.text("Bağlantı bekleniyor", "Waiting for connection");
    private boolean active = false;
    private boolean disposed = false;

    public TrayBridge(Consumer<String> onOpenPage, IntConsumer onCopyClipboardItem,
                      Consumer<String> onCopyClipboardText, Runnable onExitRequested) {
        this.onOpenPage = onOpenPage;
        this.onCopyClipboardItem = onCopyClipboardItem;
        this.onCopyClipboardText = onCopyClipboardText;
        this.onExitRequested = onExitRequested;
    }

    public boolean start() {
        if (tryStartNativeLinuxTray()) {
            active = true;
            Runtime.getRuntime().addShutdownHook(new Thread(this::disposeQuietly, "agabridge-tray-shutdown"));
            return true;
        }
        active = tryStartAwtTray();
        if (active) {
            Runtime.getRuntime().addShutdownHook(new Thread(this::disposeQuietly, "agabridge-tray-shutdown"));
        }
        return active;
    }

    public boolean isActive() {
        return active;
    }

    synchronized void refreshLanguage() {
        if (nativeWriter != null) {
            nativeWriter.println(Lang.english() ? "LANG:en" : "LANG:tr");
            nativeWriter.flush();
        }
        PopupMenu menu = awtTrayIcon == null ? null : awtTrayIcon.getPopupMenu();
        if (menu != null) {
            for (int i = 0; i < menu.getItemCount(); i++) {
                MenuItem item = menu.getItem(i);
                item.setLabel(Lang.current(item.getLabel()));
            }
        }
    }

    synchronized void refreshAccentIcon() {
        if (disposed) return;
        if (nativeWriter != null) {
            try {
                nativeWriter.println("ICON:" + writeCurrentNativeIcon());
                nativeWriter.flush();
            } catch (IOException ex) {
                System.err.println(Lang.text("AgaBridge tepsi simgesi güncellenemedi: ", "Cannot update tray icon: ") + ex.getMessage());
            }
        }
        if (awtTrayIcon != null) {
            Dimension size = awtTrayIcon.getSize();
            awtTrayIcon.setImage(AppLogo.createTrayIconImage(
                    Math.max(32, size.width * 2), Math.max(32, size.height * 2)));
        }
    }

    private static Path writeCurrentNativeIcon() throws IOException {
        Path path = Path.of(System.getProperty("user.home"), ".agabridge",
                "tray-icon-" + Theme.accent.name().toLowerCase(Locale.ROOT) + ".png");
        // Distinct paths prevent Qt from reusing the previous palette's cached pixmap.
        AppLogo.writeTrayIconPng(path);
        return path;
    }

    public synchronized void setToolTip(String text) {
        if (disposed || text == null) {
            return;
        }
        String clean = text.replace('\n', ' ').replace('\r', ' ');
        if (nativeWriter != null) {
            nativeWriter.println("TOOLTIP:" + clean);
            nativeWriter.flush();
        }
        if (awtTrayIcon != null) {
            awtTrayIcon.setToolTip(clean);
        }
    }

    public void setConnectionStatus(boolean connected, String statusText) {
        this.latestConnected = connected;
        this.latestStatusText = (statusText == null || statusText.isBlank())
                ? (connected ? Lang.text("Bağlı", "Connected") : Lang.text("Bağlantı bekleniyor", "Waiting for connection"))
                : statusText;
    }

    public synchronized void updateClipboardHistory(List<ClipboardItem> items) {
        if (disposed) {
            return;
        }
        this.latestHistory = (items == null) ? Collections.emptyList() : new ArrayList<>(items);
        int count = Math.min(latestHistory.size(), MAX_TRAY_HISTORY_ITEMS);
        if (nativeWriter != null) {
            StringBuilder json = new StringBuilder("HISTORY_JSON:[");
            for (int i = 0; i < count; i++) {
                if (i > 0) {
                    json.append(',');
                }
                json.append('"').append(escapeJson(formatPreview(latestHistory.get(i)))).append('"');
            }
            json.append(']');
            nativeWriter.println(json);
            nativeWriter.flush();
        }
        if (awtClipboardMenu != null) {
            rebuildAwtClipboardMenu(latestHistory, count);
        }
    }

    public synchronized void showNotification(String title, String body) {
        if (disposed) {
            return;
        }
        String safeTitle = (title == null || title.isBlank()) ? "AgaBridge" : title.trim();
        String safeBody = (body == null) ? "" : body.trim();
        if (nativeWriter != null) {
            String json = "NOTIFY_JSON:{\"title\":\"" + escapeJson(safeTitle)
                    + "\",\"body\":\"" + escapeJson(safeBody) + "\"}";
            nativeWriter.println(json);
            nativeWriter.flush();
        }
        if (awtTrayIcon != null) {
            awtTrayIcon.displayMessage(safeTitle, safeBody, TrayIcon.MessageType.INFO);
        }
    }

    public synchronized void dispose() {
        disposed = true;
        if (nativeWriter != null) {
            try {
                nativeWriter.println("QUIT");
                nativeWriter.flush();
                nativeWriter.close();
            } catch (Exception ignored) {
            }
            nativeWriter = null;
        }
        if (nativeProcess != null) {
            try {
                if (!nativeProcess.waitFor(300, TimeUnit.MILLISECONDS)) {
                    nativeProcess.destroyForcibly();
                }
            } catch (InterruptedException ex) {
                Thread.currentThread().interrupt();
                nativeProcess.destroyForcibly();
            }
            nativeProcess = null;
        }
        if (darkTrayPopup != null) {
            DarkTrayPopup popupRef = darkTrayPopup;
            darkTrayPopup = null;
            SwingUtilities.invokeLater(popupRef::dispose);
        }
        if (awtTrayIcon != null && SystemTray.isSupported()) {
            SystemTray.getSystemTray().remove(awtTrayIcon);
            awtTrayIcon = null;
            awtClipboardMenu = null;
        }
        active = false;
    }

    private void disposeQuietly() {
        try {
            dispose();
        } catch (Exception ignored) {
        }
    }

    private boolean tryStartNativeLinuxTray() {
        String os = System.getProperty("os.name", "").toLowerCase(Locale.ROOT);
        if (!os.contains("linux")) {
            return false;
        }
        try {
            Path configDir = Path.of(System.getProperty("user.home"), ".agabridge");
            Path iconPath = writeCurrentNativeIcon();

            Path helperPath = resolveHelperScript(configDir);
            ProcessBuilder pb = new ProcessBuilder(
                    "python3",
                    helperPath.toString(),
                    iconPath.toString(),
                    Lang.text("AgaBridge — Bağlantı bekleniyor", "AgaBridge — Waiting for connection")
            );
            pb.environment().put("AGABRIDGE_LANG", Lang.english() ? "en" : "tr");
            pb.redirectErrorStream(false);
            Process proc = pb.start();

            CountDownLatch readyLatch = new CountDownLatch(1);
            AtomicBoolean readyOk = new AtomicBoolean(false);
            BufferedReader reader = new BufferedReader(
                    new InputStreamReader(proc.getInputStream(), StandardCharsets.UTF_8)
            );
            BufferedReader errReader = new BufferedReader(
                    new InputStreamReader(proc.getErrorStream(), StandardCharsets.UTF_8)
            );
            PrintWriter writer = new PrintWriter(
                    new OutputStreamWriter(proc.getOutputStream(), StandardCharsets.UTF_8),
                    true
            );

            Thread errThread = new Thread(() -> {
                try {
                    while (errReader.readLine() != null) {
                        // Qt/Wayland stderr uyarilarini tuket ki pipe tamponu dolmasin.
                    }
                } catch (IOException ignored) {
                }
            }, "agabridge-native-tray-err");
            errThread.setDaemon(true);
            errThread.start();

            Thread readerThread = new Thread(() -> {
                try {
                    String line;
                    while ((line = reader.readLine()) != null) {
                        String trimmed = line.trim();
                        if ("READY".equals(trimmed)) {
                            readyOk.set(true);
                            readyLatch.countDown();
                        } else if ("OPEN_CURRENT".equals(trimmed)) {
                            onOpenPage.accept(null);
                        } else if (trimmed.startsWith("OPEN:")) {
                            onOpenPage.accept(trimmed.substring(5).trim());
                        } else if (trimmed.startsWith("COPY:")) {
                            try {
                                int idx = Integer.parseInt(trimmed.substring(5).trim());
                                if (onCopyClipboardItem != null) {
                                    onCopyClipboardItem.accept(idx);
                                }
                            } catch (NumberFormatException ignored) {
                            }
                        } else if ("EXIT".equals(trimmed)) {
                            onExitRequested.run();
                            break;
                        }
                    }
                } catch (IOException ignored) {
                } finally {
                    readyLatch.countDown();
                }
            }, "agabridge-native-tray");
            readerThread.setDaemon(true);
            readerThread.start();

            readyLatch.await(8000, TimeUnit.MILLISECONDS);
            if (!readyOk.get() || !proc.isAlive()) {
                proc.destroyForcibly();
                return false;
            }
            this.nativeProcess = proc;
            this.nativeWriter = writer;
            return true;
        } catch (Exception ex) {
            return false;
        }
    }

    private static Path resolveHelperScript(Path configDir) throws IOException {
        Path projectScript = Path.of("scripts", "tray_helper.py");
        if (Files.isRegularFile(projectScript)) {
            return projectScript.toAbsolutePath();
        }
        try {
            Path codeSrc = Path.of(TrayBridge.class.getProtectionDomain().getCodeSource().getLocation().toURI());
            Path cursor = Files.isDirectory(codeSrc) ? codeSrc : codeSrc.getParent();
            for (int i = 0; i < 6 && cursor != null; i++) {
                Path candidate = cursor.resolve("scripts").resolve("tray_helper.py");
                if (Files.isRegularFile(candidate)) {
                    return candidate.toAbsolutePath();
                }
                cursor = cursor.getParent();
            }
        } catch (Exception ignored) {
        }
        Files.createDirectories(configDir);
        Path fallbackScript = configDir.resolve("tray_helper.py");
        Files.writeString(fallbackScript, EMBEDDED_HELPER, StandardCharsets.UTF_8);
        return fallbackScript;
    }

    private boolean tryStartAwtTray() {
        if (!SystemTray.isSupported()) {
            return false;
        }
        try {
            SystemTray tray = SystemTray.getSystemTray();
            boolean useDarkSwingMenu = System.getProperty("os.name", "").toLowerCase(Locale.ROOT).contains("win");

            PopupMenu awtMenu = null;
            if (!useDarkSwingMenu) {
                awtMenu = new PopupMenu();
                awtMenu.add(createAwtItem(Lang.text("Ana sayfa", "Home"), "HOME"));

                awtClipboardMenu = new Menu(Lang.text("Pano", "Clipboard"));
                rebuildAwtClipboardMenu(null, 0);
                awtMenu.add(awtClipboardMenu);

                awtMenu.add(createAwtItem(Lang.text("Dosyalar", "Files"), "FILES"));
                awtMenu.add(createAwtItem(Lang.text("Bildirimler", "Notifications"), "NOTIFICATIONS"));
                awtMenu.add(createAwtItem(Lang.text("Ekran yansıtma", "Screen mirroring"), "SCREEN"));
                awtMenu.add(createAwtItem(Lang.text("Uzak fare", "Remote mouse"), "MOUSE"));
                awtMenu.add(createAwtItem(Lang.text("Oyun kolu", "Gamepad"), "GAMEPAD"));
                awtMenu.add(createAwtItem(Lang.text("Ayarlar", "Settings"), "SETTINGS"));
                awtMenu.addSeparator();

                MenuItem exitItem = new MenuItem(Lang.text("Çıkış", "Quit"));
                exitItem.addActionListener(e -> onExitRequested.run());
                awtMenu.add(exitItem);
            }

            Dimension traySize = tray.getTrayIconSize();
            int iconW = Math.max(32, traySize.width * 2);
            int iconH = Math.max(32, traySize.height * 2);
            awtTrayIcon = new TrayIcon(
                    AppLogo.createTrayIconImage(iconW, iconH),
                    Lang.text("AgaBridge — Bağlantı bekleniyor", "AgaBridge — Waiting for connection"),
                    awtMenu
            );
            awtTrayIcon.setImageAutoSize(true);
            awtTrayIcon.addActionListener(e -> onOpenPage.accept(null));
            awtTrayIcon.addMouseListener(new MouseAdapter() {
                @Override
                public void mouseClicked(MouseEvent e) {
                    if (e.getButton() == MouseEvent.BUTTON1) {
                        hideDarkPopup();
                        onOpenPage.accept(null);
                    }
                }

                @Override
                public void mouseReleased(MouseEvent e) {
                    if (useDarkSwingMenu && (e.isPopupTrigger() || e.getButton() == MouseEvent.BUTTON3)) {
                        Point screenPt = resolveLogicalPointerLocation(e);
                        SwingUtilities.invokeLater(() -> showDarkPopup(screenPt));
                    }
                }
            });
            tray.add(awtTrayIcon);
            return true;
        } catch (Exception ex) {
            awtTrayIcon = null;
            awtClipboardMenu = null;
            return false;
        }
    }

    private static Point resolveLogicalPointerLocation(MouseEvent e) {
        try {
            PointerInfo info = MouseInfo.getPointerInfo();
            if (info != null && info.getLocation() != null) {
                return info.getLocation();
            }
        } catch (Throwable ignored) {
        }
        return e.getLocationOnScreen();
    }

    private void showDarkPopup(Point anchor) {
        if (disposed) {
            return;
        }
        if (darkTrayPopup == null) {
            darkTrayPopup = new DarkTrayPopup();
        }
        darkTrayPopup.showAt(anchor, latestConnected, latestStatusText, latestHistory);
    }

    private void hideDarkPopup() {
        if (darkTrayPopup != null) {
            SwingUtilities.invokeLater(() -> {
                if (darkTrayPopup != null) {
                    darkTrayPopup.setVisible(false);
                }
            });
        }
    }

    private final class DarkTrayPopup extends JDialog {
        private static final int MAX_QUICK_CLIPBOARD = 5;
        private static final int MENU_WIDTH = 208;
        private static final int SUBMENU_GAP = 5;
        private static final Color MENU_SURFACE = new Color(31, 31, 31);
        private static final Color MENU_EDGE = new Color(55, 55, 55);
        private static final Color MENU_LINE = new Color(68, 68, 68);
        private static final Color MENU_HOVER = new Color(52, 52, 52);
        private static final Color MENU_TEXT = new Color(241, 241, 241);
        private static final Color MENU_MUTED = new Color(174, 174, 174);
        private static final int CLIPBOARD_WIDTH = 286;
        private final JPanel root;
        private final JPanel card;
        private final JPanel clipboardCard;
        private javax.swing.JWindow clipboardWindow;
        private JComponent clipboardTrigger;
        private long lastShownAtMs = 0L;

        DarkTrayPopup() {
            super((java.awt.Frame) null);
            setUndecorated(true);
            setAlwaysOnTop(true);
            setFocusableWindowState(true);
            setBackground(MENU_SURFACE);

            root = new JPanel(new BorderLayout());
            root.setBackground(MENU_SURFACE);
            card = trayCard();
            clipboardCard = trayCard();
            root.add(card, BorderLayout.CENTER);
            setContentPane(root);

            getRootPane().registerKeyboardAction(
                    e -> setVisible(false),
                    KeyStroke.getKeyStroke(KeyEvent.VK_ESCAPE, 0),
                    JComponent.WHEN_IN_FOCUSED_WINDOW
            );
            addWindowFocusListener(new WindowAdapter() {
                @Override
                public void windowLostFocus(WindowEvent e) {
                    if (e.getOppositeWindow() == clipboardWindow && clipboardWindow != null) return;
                    if (System.currentTimeMillis() - lastShownAtMs > 180L) {
                        setVisible(false);
                    }
                }
            });
        }

        void showAt(Point anchor, boolean connected, String statusText, List<ClipboardItem> history) {
            hideClipboard();
            root.removeAll();
            root.add(card, BorderLayout.CENTER);
            rebuild(connected, statusText, history);
            pack();
            Dimension pref = getPreferredSize();
            int width = pref.width;
            int height = pref.height;
            setSize(width, height);

            Point placed = computePopupLocation(anchor, width, height);
            setLocation(placed);
            lastShownAtMs = System.currentTimeMillis();
            setVisible(true);
            WindowsWindowHelper.applyDarkPopupChrome(this);
            WindowsWindowHelper.bringToForeground(this);
            toFront();
            requestFocus();
        }

        private void rebuild(boolean connected, String statusText, List<ClipboardItem> history) {
            card.removeAll();

            // Ust baslik + canli baglanti durumu
            JPanel header = new JPanel(new BorderLayout(8, 0));
            header.setOpaque(false);
            header.setBorder(new EmptyBorder(3, 13, 5, 13));
            header.setAlignmentX(Component.LEFT_ALIGNMENT);

            Image miniLogo = AppLogo.createTrayIconImage(32, 32);
            JComponent logoIcon = new JComponent() {
                @Override
                public Dimension getPreferredSize() {
                    return new Dimension(20, 20);
                }

                @Override
                protected void paintComponent(Graphics g) {
                    Graphics2D g2 = (Graphics2D) g.create();
                    g2.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BICUBIC);
                    g2.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
                    g2.drawImage(miniLogo, 0, (getHeight() - 20) / 2, 20, 20, null);
                    g2.dispose();
                }
            };

            JPanel titles = new JPanel();
            titles.setOpaque(false);
            titles.setLayout(new BoxLayout(titles, BoxLayout.Y_AXIS));

            JLabel brand = new JLabel("AgaBridge");
            brand.setFont(Theme.FONT_BODY_BOLD);
            brand.setForeground(MENU_TEXT);

            JLabel sub = new JLabel((connected ? "● " : "○ ") + statusText);
            sub.setFont(Theme.uiFont(java.awt.Font.PLAIN, 11));
            sub.setForeground(connected ? Theme.SUCCESS : MENU_MUTED);

            titles.add(brand);
            titles.add(sub);

            header.add(logoIcon, BorderLayout.WEST);
            header.add(titles, BorderLayout.CENTER);
            card.add(header);
            card.add(divider());

            card.add(menuRow(Lang.text("Ana sayfa", "Home"), null, false, () -> onOpenPage.accept("HOME")));
            clipboardTrigger = menuRow(Lang.text("Pano", "Clipboard"), "\u203a", false, this::showClipboard, false);
            card.add(clipboardTrigger);
            card.add(menuRow(Lang.text("Bildirimler", "Notifications"), null, false,
                    () -> onOpenPage.accept("NOTIFICATIONS")));
            card.add(menuRow(Lang.text("Ayarlar", "Settings"), null, false,
                    () -> onOpenPage.accept("SETTINGS")));
            card.add(divider());
            card.add(menuRow(Lang.text("\u00c7\u0131k\u0131\u015f", "Quit"), null, true, onExitRequested));
            sizeCard(card, MENU_WIDTH);

            clipboardCard.removeAll();
            JLabel heading = new JLabel(Lang.text("Son kopyalananlar", "Recent copies"));
            heading.setFont(Theme.FONT_SMALL_BOLD);
            heading.setForeground(MENU_MUTED);
            heading.setBorder(new EmptyBorder(5, 13, 5, 13));
            heading.setAlignmentX(Component.LEFT_ALIGNMENT);
            clipboardCard.add(heading);

            int count = history == null ? 0 : Math.min(history.size(), MAX_QUICK_CLIPBOARD);
            if (count == 0) {
                JLabel empty = new JLabel(Lang.text("Pano ge\u00e7mi\u015fi bo\u015f", "Clipboard history is empty"));
                empty.setFont(Theme.FONT_SMALL);
                empty.setForeground(MENU_MUTED);
                empty.setBorder(new EmptyBorder(6, 13, 6, 13));
                empty.setAlignmentX(Component.LEFT_ALIGNMENT);
                clipboardCard.add(empty);
            }
            for (int i = 0; i < count; i++) {
                ClipboardItem entry = history.get(i);
                String preview = formatPreview(entry);
                if (preview.codePointCount(0, preview.length()) > 31) {
                    preview = preview.substring(0, preview.offsetByCodePoints(0, 30)) + "\u2026";
                }
                clipboardCard.add(menuRow(preview, Lang.text("Kopyala", "Copy"), false, () -> {
                    if (entry != null && entry.content() != null) {
                        onCopyClipboardText.accept(entry.content());
                    }
                }));
            }
            clipboardCard.add(divider());
            clipboardCard.add(menuRow(Lang.text("Pano sayfas\u0131n\u0131 a\u00e7", "Open clipboard"), null, false,
                    () -> onOpenPage.accept("CLIPBOARD")));
            sizeCard(clipboardCard, CLIPBOARD_WIDTH);
        }

        private void showClipboard() {
            if (!isShowing() || clipboardTrigger == null || !clipboardTrigger.isShowing()) {
                return;
            }
            if (clipboardWindow == null) {
                clipboardWindow = new javax.swing.JWindow(this);
                clipboardWindow.setType(java.awt.Window.Type.POPUP);
                clipboardWindow.setFocusableWindowState(false);
                clipboardWindow.setAutoRequestFocus(false);
                clipboardWindow.setAlwaysOnTop(true);
                clipboardWindow.setBackground(MENU_SURFACE);
                clipboardWindow.setContentPane(clipboardCard);
            }
            if (clipboardWindow.isVisible()) {
                return;
            }
            Rectangle main = getBounds();
            Rectangle work = availableBounds(new Point(main.x + main.width / 2, main.y + main.height / 2));
            Dimension sub = clipboardCard.getPreferredSize();
            int width = Math.min(work.width, sub.width);
            int height = Math.min(work.height, sub.height);
            boolean left = opensLeft(main, work, width + SUBMENU_GAP);
            int x = Math.clamp(left ? main.x - width - SUBMENU_GAP
                    : main.x + main.width + SUBMENU_GAP, work.x, work.x + work.width - width);
            int y = Math.clamp(clipboardTrigger.getLocationOnScreen().y - 5,
                    work.y, work.y + work.height - height);
            clipboardWindow.setBounds(x, y, width, height);
            clipboardWindow.setVisible(true);
            WindowsWindowHelper.applyDarkPopupChrome(clipboardWindow);
        }

        private void hideClipboard() {
            if (clipboardWindow != null) {
                clipboardWindow.setVisible(false);
            }
        }

        @Override
        public void setVisible(boolean visible) {
            if (!visible) hideClipboard();
            super.setVisible(visible);
        }

        private static boolean opensLeft(Rectangle main, Rectangle available, int width) {
            int spaceRight = available.x + available.width - main.x - main.width;
            return spaceRight < width && main.x - available.x >= spaceRight;
        }

        private static JPanel trayCard() {
            JPanel panel = new JPanel();
            panel.setBackground(MENU_SURFACE);
            panel.setLayout(new BoxLayout(panel, BoxLayout.Y_AXIS));
            panel.setBorder(BorderFactory.createCompoundBorder(
                    BorderFactory.createLineBorder(MENU_EDGE, 1),
                    new EmptyBorder(5, 0, 5, 0)
            ));
            return panel;
        }

        private static void sizeCard(JPanel panel, int width) {
            int height = panel.getLayout().preferredLayoutSize(panel).height;
            panel.setPreferredSize(new Dimension(width, height));
        }
        private JComponent divider() {
            JComponent line = new JComponent() {
                @Override
                protected void paintComponent(Graphics g) {
                    g.setColor(MENU_LINE);
                    g.fillRect(0, getHeight() / 2, getWidth(), 1);
                }
            };
            line.setAlignmentX(Component.LEFT_ALIGNMENT);
            line.setPreferredSize(new Dimension(1, 9));
            line.setMinimumSize(new Dimension(1, 9));
            line.setMaximumSize(new Dimension(Integer.MAX_VALUE, 9));
            return line;
        }

        private JComponent menuRow(String labelText, String hintText, boolean danger, Runnable action) {
            return menuRow(labelText, hintText, danger, action, true);
        }

        private JComponent menuRow(String labelText, String hintText, boolean danger, Runnable action,
                                   boolean dismiss) {
            final boolean[] hovered = {false};
            JPanel row = new JPanel(new BorderLayout(10, 0)) {
                @Override
                protected void paintComponent(Graphics g) {
                    if (hovered[0] || isFocusOwner()) {
                        Graphics2D g2 = (Graphics2D) g.create();
                        g2.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
                        g2.setColor(MENU_HOVER);
                        g2.fillRect(0, 0, getWidth(), getHeight());
                        g2.dispose();
                    }
                    super.paintComponent(g);
                }
            };
            row.setOpaque(false);
            row.setAlignmentX(Component.LEFT_ALIGNMENT);
            row.setBorder(new EmptyBorder(6, 13, 6, 13));
            row.setCursor(Cursor.getPredefinedCursor(Cursor.HAND_CURSOR));
            row.setPreferredSize(new Dimension(1, 30));
            row.setMinimumSize(new Dimension(1, 30));
            row.setMaximumSize(new Dimension(Integer.MAX_VALUE, 30));

            row.setFocusable(true);
            row.getAccessibleContext().setAccessibleName(labelText);
            row.addFocusListener(new java.awt.event.FocusAdapter() {
                @Override public void focusGained(java.awt.event.FocusEvent e) { row.repaint(); }
                @Override public void focusLost(java.awt.event.FocusEvent e) { row.repaint(); }
            });
            Runnable activate = () -> {
                if (dismiss) {
                    setVisible(false);
                }
                action.run();
            };
            for (int key : new int[] { KeyEvent.VK_ENTER, KeyEvent.VK_SPACE, KeyEvent.VK_RIGHT, KeyEvent.VK_LEFT }) {
                if (dismiss && (key == KeyEvent.VK_RIGHT || key == KeyEvent.VK_LEFT)) continue;
                row.registerKeyboardAction(e -> activate.run(), KeyStroke.getKeyStroke(key, 0),
                        JComponent.WHEN_FOCUSED);
            }

            JLabel lbl = new JLabel(labelText);
            lbl.putClientProperty("html.disable", Boolean.TRUE);
            lbl.setFont(Theme.FONT_SMALL);
            lbl.setForeground(MENU_TEXT);
            row.add(lbl, BorderLayout.CENTER);

            if (hintText != null && !hintText.isEmpty()) {
                JLabel hint = new JLabel(hintText);
                hint.setFont(Theme.uiFont(java.awt.Font.PLAIN, 10));
                hint.setForeground(MENU_MUTED);
                row.add(hint, BorderLayout.EAST);
            }

            row.addMouseListener(new MouseAdapter() {
                @Override
                public void mouseEntered(MouseEvent e) {
                    hovered[0] = true;
                    row.repaint();
                    if (!dismiss) showClipboard();
                    else if (row.getParent() == card) hideClipboard();
                }

                @Override
                public void mouseExited(MouseEvent e) {
                    hovered[0] = false;
                    row.repaint();
                }

                @Override
                public void mousePressed(MouseEvent e) {
                    if (SwingUtilities.isLeftMouseButton(e)) {
                        activate.run();
                    }
                }
            });
            return row;
        }

        private Rectangle availableBounds(Point anchor) {
            GraphicsConfiguration gc = findGraphicsConfig(anchor);
            Rectangle bounds = gc != null
                    ? gc.getBounds()
                    : new Rectangle(Toolkit.getDefaultToolkit().getScreenSize());
            Insets insets = gc != null
                    ? Toolkit.getDefaultToolkit().getScreenInsets(gc)
                    : new Insets(0, 0, 48, 0);

            return new Rectangle(bounds.x + insets.left + 8, bounds.y + insets.top + 8,
                    Math.max(1, bounds.width - insets.left - insets.right - 16),
                    Math.max(1, bounds.height - insets.top - insets.bottom - 16));
        }

        private Point computePopupLocation(Point anchor, int width, int height) {
            Rectangle work = availableBounds(anchor);
            int minX = work.x;
            int maxX = Math.max(minX, work.x + work.width - width);
            int minY = work.y;
            int maxY = Math.max(minY, work.y + work.height - height);

            int x = anchor.x - width + 18;
            int y = anchor.y - height - 10;
            if (y < minY) {
                y = anchor.y + 10;
            }
            x = Math.max(minX, Math.min(maxX, x));
            y = Math.max(minY, Math.min(maxY, y));
            return new Point(x, y);
        }

        private GraphicsConfiguration findGraphicsConfig(Point pt) {
            try {
                for (GraphicsDevice gd : GraphicsEnvironment.getLocalGraphicsEnvironment().getScreenDevices()) {
                    GraphicsConfiguration gc = gd.getDefaultConfiguration();
                    if (gc.getBounds().contains(pt)) {
                        return gc;
                    }
                }
            } catch (Throwable ignored) {
            }
            return null;
        }
    }

    private void rebuildAwtClipboardMenu(List<ClipboardItem> items, int count) {
        awtClipboardMenu.removeAll();
        awtClipboardMenu.add(createAwtItem(Lang.text("Panoyu aç", "Open clipboard"), "CLIPBOARD"));
        awtClipboardMenu.addSeparator();
        if (items == null || count == 0) {
            MenuItem empty = new MenuItem(Lang.text("Pano geçmişi boş", "Clipboard history is empty"));
            empty.setEnabled(false);
            awtClipboardMenu.add(empty);
            return;
        }
        for (int i = 0; i < count; i++) {
            final int index = i;
            MenuItem entry = new MenuItem(formatPreview(items.get(i)));
            entry.addActionListener(e -> {
                if (onCopyClipboardItem != null) {
                    onCopyClipboardItem.accept(index);
                }
            });
            awtClipboardMenu.add(entry);
        }
    }

    private MenuItem createAwtItem(String label, String pageId) {
        MenuItem item = new MenuItem(label);
        item.addActionListener(e -> onOpenPage.accept(pageId));
        return item;
    }

    private static String formatPreview(ClipboardItem item) {
        if (item == null || item.content() == null) {
            return "";
        }
        String singleLine = item.content()
                .replace('\r', ' ')
                .replace('\n', ' ')
                .replace('\t', ' ')
                .replaceAll("\\s+", " ")
                .trim();
        if (singleLine.length() > MAX_PREVIEW_CHARS) {
            singleLine = singleLine.substring(0, MAX_PREVIEW_CHARS - 1) + "…";
        }
        String time = item.formattedTime();
        String shortTime = (time != null && time.length() >= 5) ? time.substring(0, 5) : "";
        return shortTime.isEmpty() ? singleLine : (shortTime + " · " + singleLine);
    }

    private static String escapeJson(String s) {
        StringBuilder out = new StringBuilder(s.length() + 16);
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            switch (c) {
                case '"' -> out.append("\\\"");
                case '\\' -> out.append("\\\\");
                case '\b' -> out.append("\\b");
                case '\f' -> out.append("\\f");
                case '\n' -> out.append("\\n");
                case '\r' -> out.append("\\r");
                case '\t' -> out.append("\\t");
                default -> {
                    if (c < 0x20) {
                        out.append(String.format("\\u%04x", (int) c));
                    } else {
                        out.append(c);
                    }
                }
            }
        }
        return out.toString();
    }
}
