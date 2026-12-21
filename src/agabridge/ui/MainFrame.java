package agabridge.ui;

import agabridge.model.AppSettings;
import agabridge.model.ClipboardItem;
import agabridge.model.ClipboardItem.Source;
import agabridge.model.ConnectionState;
import agabridge.model.NotificationItem;
import agabridge.protocol.SyncMessage;
import agabridge.service.ClipboardService;
import agabridge.service.DesktopMediaService;
import agabridge.service.DesktopNotificationMonitor;
import agabridge.service.DesktopNotificationService;
import agabridge.service.InstanceCoordinator;
import agabridge.service.LanSyncTransport;
import agabridge.service.RemoteGamepadService;
import agabridge.service.RemoteMouseService;
import agabridge.service.ScreenMirrorService;
import agabridge.service.SettingsStore;
import agabridge.service.SyncTransport;
import agabridge.ui.CommandPaletteDialog.ActionItem;
import java.awt.BasicStroke;
import java.awt.BorderLayout;
import java.awt.Color;
import java.awt.Component;
import java.awt.Cursor;
import java.awt.Dimension;
import java.awt.FlowLayout;
import java.awt.Graphics;
import java.awt.Graphics2D;
import java.awt.GraphicsConfiguration;
import java.awt.Insets;
import java.awt.Point;
import java.awt.Rectangle;
import java.awt.RenderingHints;
import java.awt.Toolkit;
import java.awt.event.ActionEvent;
import java.awt.event.ComponentAdapter;
import java.awt.event.ComponentEvent;
import java.awt.event.InputEvent;
import java.awt.event.KeyEvent;
import java.awt.event.MouseAdapter;
import java.awt.event.MouseEvent;
import java.awt.event.WindowAdapter;
import java.awt.event.WindowEvent;
import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import javax.swing.AbstractAction;
import javax.swing.ActionMap;
import javax.swing.BorderFactory;
import javax.swing.Box;
import javax.swing.BoxLayout;
import javax.swing.InputMap;
import javax.swing.JButton;
import javax.swing.JComponent;
import javax.swing.JDialog;
import javax.swing.JFrame;
import javax.swing.JLabel;
import javax.swing.JLayeredPane;
import javax.swing.JPanel;
import javax.swing.JPopupMenu;
import javax.swing.JTextArea;
import javax.swing.KeyStroke;
import javax.swing.SwingUtilities;
import javax.swing.Timer;
import javax.swing.border.EmptyBorder;

/**
 * Masaustu Pano Senkronizasyonu ana penceresi.
 * Arayuzu gercek servis katmanina (ClipboardService, SettingsStore, LanSyncTransport) baglar.
 */
public class MainFrame extends JFrame {
    private static final String PAGE_HOME = "HOME";
    private static final String PAGE_CLIPBOARD = "CLIPBOARD";
    private static final String PAGE_FILES = "FILES";
    private static final String PAGE_NOTIFICATIONS = "NOTIFICATIONS";
    private static final String PAGE_SCREEN = "SCREEN";
    private static final String PAGE_MOUSE = "MOUSE";
    private static final String PAGE_GAMEPAD = "GAMEPAD";
    private static final String PAGE_SETTINGS = "SETTINGS";

    private static final String[] PAGES = {PAGE_HOME, PAGE_CLIPBOARD, PAGE_FILES, PAGE_NOTIFICATIONS,
            PAGE_SCREEN, PAGE_MOUSE, PAGE_GAMEPAD, PAGE_SETTINGS};

    private static final String[] PAGE_TITLES = {Lang.text("Ana sayfa", "Home"), Lang.text("Pano", "Clipboard"), Lang.text("Dosyalar", "Files"), Lang.text("Bildirimler", "Notifications"),
            Lang.text("Ekran yansıtma", "Screen mirroring"), Lang.text("Uzak fare", "Remote mouse"), Lang.text("Oyun kolu", "Gamepad"), Lang.text("Ayarlar", "Settings")};

    private final SettingsStore settingsStore;
    private final ClipboardService clipboardService;
    private final DesktopNotificationMonitor desktopNotificationMonitor;
    private final DesktopMediaService desktopMediaService;
    private final SyncTransport transport;
    private final RemoteMouseService remoteMouseService;
    private final RemoteGamepadService remoteGamepadService;
    private final ScreenMirrorService screenMirrorService;
    private final InstanceCoordinator instanceCoordinator;
    private final boolean forceStartMinimized;
    private volatile AppSettings currentSettings;
    private final java.util.concurrent.atomic.AtomicBoolean shuttingDown = new java.util.concurrent.atomic.AtomicBoolean(false);
    private boolean wasConnected = false;

    private KaroPages contentPanel;
    private int unread;
    private String connectedSummary;

    private void showBattery(int percent) {
        homeView.setBattery(percent);
        if (connectedSummary == null) return;
        statusTextLabel.setText(connectedSummary + (percent < 0 ? Lang.text("  ·  Bağlı", "  ·  Connected") : (Lang.english() ? "  ·  Battery " + percent + "%" : "  ·  Pil %" + percent)));
        updateResponsiveChrome();
    }


    private JPanel windowTitleBar;
    private JButton viewMenuBtn;
    private JButton pagesButton;
    private JButton brandButton;
    private int currentZoomPercent = 100;
    private Timer feedbackTimer;
    private RoundedPanel feedbackBox;
    private boolean latencyPillWanted = false;
    private boolean alwaysOnTopPref = false;

    private JLabel pageTitleLabel;
    private RoundedPanel latencyPill;
    private JLabel latencyLabel;
    private RoundedPanel statusPill;
    private JLabel statusDotLabel;
    private JLabel statusTextLabel;
    private StyledButton topDisconnectBtn;
    private JLabel feedbackLabel;

    private HomeView homeView;
    private ClipboardView clipboardView;
    private FilesView filesView;
    private NotificationsView notificationsView;
    private final java.util.List<NotificationItem> notificationHistory = new java.util.ArrayList<>();
    private RemoteMouseView remoteMouseView;
    private RemoteGamepadView remoteGamepadView;
    private ScreenMirrorView screenMirrorView;
    private SettingsView settingsView;
    private TrayBridge trayBridge;
    private boolean trayActive = false;
    private JPanel rootPanel;
    private boolean customMaximized = false;
    private Rectangle normalBounds;
    private WindowControlButton maximizeBtn;
    private final List<ResizeHandle> resizeHandles = new ArrayList<>(8);
    private Timer pingTimer;

    public MainFrame() {
        this(null, false);
    }

    public MainFrame(InstanceCoordinator instanceCoordinator, boolean forceStartMinimized) {
        super("AgaBridge");
        this.instanceCoordinator = instanceCoordinator;
        this.forceStartMinimized = forceStartMinimized;
        setUndecorated(true);
        setSize(1060, 720);
        setMinimumSize(new Dimension(640, 520));
        setLocationRelativeTo(null);
        setBackground(Theme.BG_SHELL);
        setIconImages(AppLogo.createWindowIcons());
        AppLogo.refreshLauncher();

        this.settingsStore = new SettingsStore();
        this.currentSettings = settingsStore.load();
        this.clipboardService = new ClipboardService();
        this.transport = new LanSyncTransport();
        this.desktopNotificationMonitor = new DesktopNotificationMonitor((appName, summary, body) -> {
            if (!currentSettings.forwardDesktopNotifications()) {
                return;
            }
            transport.sendNotification("DESKTOP_NOTIFICATION", summary, body, appName);
            SwingUtilities.invokeLater(() -> addNotificationRecord(new NotificationItem(
                    appName,
                    summary,
                    body,
                    "DESKTOP_NOTIFICATION",
                    NotificationItem.Source.DESKTOP,
                    System.currentTimeMillis()
            )));
        });
        this.desktopMediaService = new DesktopMediaService(
                () -> transport.getState().connected(),
                transport::sendMediaState
        );
        this.remoteMouseService = new RemoteMouseService();
        this.remoteGamepadService = new RemoteGamepadService();
        this.screenMirrorService = new ScreenMirrorService();

        setupSystemTray();
        setDefaultCloseOperation(trayActive ? JFrame.HIDE_ON_CLOSE : JFrame.DISPOSE_ON_CLOSE);

        rootPanel = new JPanel(new BorderLayout());
        rootPanel.setBackground(Theme.BG_SHELL);
        rootPanel.setBorder(BorderFactory.createLineBorder(Theme.BORDER_SUBTLE, 1));
        setContentPane(rootPanel);

        rootPanel.add(buildWorkspace(), BorderLayout.CENTER);
        rootPanel.add(buildWindowTitleBar(), BorderLayout.NORTH);
        buildFeedback();

        addWindowFocusListener(new WindowAdapter() {
            @Override public void windowGainedFocus(WindowEvent e) {
                if (notificationsView.isShowing()) {
                    unread = 0;
                    homeView.setUnread(0);
                }
            }
        });
        installResizeHandler();
        wireServices();
        installKeyboardShortcuts();
        setAlwaysOnTopPref(currentSettings.alwaysOnTop(), false);
        applyZoomPercent(currentSettings.uiZoomPercent(), false);
        switchPage(PAGE_HOME);
    }

    public boolean shouldStartVisible() {
        return !(trayActive && (forceStartMinimized || currentSettings.startMinimized()));
    }

    private StyledButton chromeButton(String label, String tip, Runnable action) {
        StyledButton button = new StyledButton(label, Theme.BG_CARD, Theme.BG_CARD_ALT,
                Theme.TEXT_PRIMARY, 13, Theme.FONT_BODY_BOLD);
        button.setMargin(new Insets(4, 9, 4, 9));
        button.getAccessibleContext().setAccessibleName(tip);
        button.setToolTipText(tip);
        button.addActionListener(e -> action.run());
        return button;
    }

    private JPanel buildWindowTitleBar() {
        windowTitleBar = Karo.panel(new BorderLayout(10, 0));
        windowTitleBar.setBorder(new EmptyBorder(12, 22, 9, 10));
        JPanel left = Karo.panel(new FlowLayout(FlowLayout.LEFT, 0, 0));
        brandButton = new JButton("AgaBridge");
        brandButton.setIconTextGap(9);
        brandButton.setFont(Theme.uiSemibold(19));
        brandButton.setForeground(Theme.TEXT_PRIMARY);
        brandButton.setBorder(BorderFactory.createEmptyBorder(0, 0, 0, 12));
        brandButton.setFocusPainted(false);
        brandButton.setContentAreaFilled(false);
        brandButton.setIcon(new javax.swing.Icon() {
            private Color last;
            private java.awt.Image image;
            public int getIconWidth() { return 34; }
            public int getIconHeight() { return 34; }
            public void paintIcon(Component c, Graphics g, int x, int y) {
                if (last != Theme.ACCENT) {
                    last = Theme.ACCENT;
                    image = AppLogo.brandMark(34);
                }
                g.drawImage(image, x, y, null);
            }
        });
        brandButton.addFocusListener(new java.awt.event.FocusAdapter() {
            @Override public void focusGained(java.awt.event.FocusEvent e) {
                if (e.getCause().name().startsWith("TRAVERSAL")) brandButton.setForeground(Theme.ACCENT);
            }
            @Override public void focusLost(java.awt.event.FocusEvent e) {
                brandButton.setForeground(Theme.TEXT_PRIMARY);
            }
        });
        brandButton.setCursor(Cursor.getPredefinedCursor(Cursor.HAND_CURSOR));
        brandButton.setToolTipText(Lang.text("Ana sayfa  ·  Ctrl+1", "Home  ·  Ctrl+1"));
        brandButton.addActionListener(e -> switchPage(PAGE_HOME));
        left.add(brandButton);
        pageTitleLabel = Karo.label("", Theme.FONT_SECTION, Theme.TEXT_SECONDARY);
        pageTitleLabel.setMinimumSize(new Dimension(0, 0));

        JPanel controls = Karo.panel(new FlowLayout(FlowLayout.RIGHT, 5, 0));
        latencyPill = new RoundedPanel(18, Theme.BG_CARD, null, new FlowLayout(FlowLayout.CENTER, 10, 6));
        latencyLabel = Karo.label("-- ms", Theme.FONT_SMALL_BOLD, Theme.ACCENT);
        latencyPill.add(latencyLabel);
        latencyPill.setVisible(false);
        controls.add(latencyPill);
        statusPill = new RoundedPanel(18, Theme.BG_CARD, null, new FlowLayout(FlowLayout.CENTER, 8, 6));
        statusDotLabel = Karo.label("●", Theme.FONT_SMALL, Theme.ACCENT);
        statusTextLabel = Karo.label(Lang.text("Bağlantı bekleniyor", "Waiting for connection"), Theme.FONT_SMALL, Theme.TEXT_SECONDARY);
        statusPill.add(statusDotLabel);
        statusPill.add(statusTextLabel);
        controls.add(statusPill);
        topDisconnectBtn = chromeButton(Lang.text("Bağlantıyı kes", "Disconnect"), Lang.text("Bağlantıyı kes", "Disconnect"), this::confirmAndDisconnect);
        topDisconnectBtn.setColors(Theme.DANGER_BG, Theme.BG_CARD_ALT, Theme.DANGER);
        topDisconnectBtn.setVisible(false);
        controls.add(topDisconnectBtn);
        pagesButton = chromeButton("", Lang.text("Sayfalar  ·  Ctrl+B", "Pages  ·  Ctrl+B"), this::showPages);
        pagesButton.setIcon(new javax.swing.Icon() {
            public int getIconWidth() { return 18; }
            public int getIconHeight() { return 18; }
            public void paintIcon(Component c, Graphics graphics, int x, int y) {
                Graphics2D g = (Graphics2D) graphics.create();
                g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
                g.setStroke(new BasicStroke(1.6f));
                for (int i = 0; i < 4; i++) g.drawRoundRect(x+1+i%2*9, y+1+i/2*9, 6, 6, 2, 2);
                g.dispose();
            }
        });
        pagesButton.getAccessibleContext().setAccessibleName(Lang.text("Sayfalar", "Pages"));
        controls.add(pagesButton);
        viewMenuBtn = chromeButton("•••", Lang.text("Görünüm ve komutlar", "View and commands"), this::showViewMenu);
        controls.add(viewMenuBtn);
        controls.add(Box.createHorizontalStrut(5));

        WindowControlButton minBtn = new WindowControlButton(WindowControlButton.Kind.MINIMIZE, Lang.text("Simge Durumuna Küçült", "Minimize"));
        minBtn.addActionListener(e -> setExtendedState(getExtendedState() | JFrame.ICONIFIED));

        maximizeBtn = new WindowControlButton(WindowControlButton.Kind.MAXIMIZE, Lang.text("Büyüt / Küçült", "Maximize / restore"));
        maximizeBtn.addActionListener(e -> toggleMaximizeRestore());

        WindowControlButton closeBtn = new WindowControlButton(
                WindowControlButton.Kind.CLOSE,
                trayActive ? Lang.text("Tepsiye Gizle", "Hide in tray") : Lang.text("Kapat", "Close")
        );
        closeBtn.addActionListener(e -> handleWindowCloseAction());

        controls.add(minBtn);
        controls.add(maximizeBtn);
        controls.add(closeBtn);

        MouseAdapter dragHandler = new MouseAdapter() {
            private Point pressScreen;
            private Point startOrigin;
            private boolean systemMoveActive = false;
            private boolean dragging;
            private long lastMoveMs = 0L;

            @Override
            public void mousePressed(MouseEvent e) {
                if (SwingUtilities.isLeftMouseButton(e)) {
                    if (e.getClickCount() == 2) {
                        toggleMaximizeRestore();
                        pressScreen = null;
                        startOrigin = null;
                        systemMoveActive = false;
                        return;
                    }
                    pressScreen = e.getLocationOnScreen();
                    startOrigin = getLocation();
                    systemMoveActive = false;
                    dragging = false;
                    lastMoveMs = 0L;
                }
            }

            @Override
            public void mouseReleased(MouseEvent e) {
                pressScreen = null;
                startOrigin = null;
                systemMoveActive = false;
                dragging = false;
            }

            @Override
            public void mouseDragged(MouseEvent e) {
                if (systemMoveActive || pressScreen == null || startOrigin == null
                        || (e.getModifiersEx() & MouseEvent.BUTTON1_DOWN_MASK) == 0) {
                    return;
                }
                Point curScreen = e.getLocationOnScreen();
                int dx = curScreen.x - pressScreen.x;
                int dy = curScreen.y - pressScreen.y;
                if (!dragging && Math.abs(dx) < 3 && Math.abs(dy) < 3) {
                    return;
                }

                dragging = true;
                if (customMaximized && normalBounds != null) {
                    float ratioX = Math.clamp((float) (pressScreen.x - getX()) / Math.max(1, getWidth()), 0f, 1f);
                    toggleMaximizeRestore();
                    int newX = Math.round(curScreen.x - normalBounds.width * ratioX);
                    int newY = curScreen.y - 16;
                    setLocation(newX, newY);
                    Toolkit.getDefaultToolkit().sync();
                    startOrigin = new Point(newX, newY);
                    pressScreen = curScreen;
                    dx = 0;
                    dy = 0;
                }

                // Windows may accept the asynchronous native message without starting a move.
                // Keep the direct Swing movement path on Windows.
                if (X11WindowMover.startSystemMoveResize(MainFrame.this, X11WindowMover.DIR_MOVE)) {
                    systemMoveActive = true;
                    pressScreen = null;
                    startOrigin = null;
                    return;
                }

                long now = System.currentTimeMillis();
                if (now - lastMoveMs < 14L) {
                    return;
                }
                lastMoveMs = now;
                setLocation(startOrigin.x + dx, startOrigin.y + dy);
                Toolkit.getDefaultToolkit().sync();
            }
        };
        for (Component region : new Component[] { windowTitleBar, pageTitleLabel, left, controls,
                latencyPill, latencyLabel, statusPill, statusDotLabel, statusTextLabel }) {
            region.addMouseListener(dragHandler);
            region.addMouseMotionListener(dragHandler);
        }
        windowTitleBar.add(left, BorderLayout.WEST);
        windowTitleBar.add(pageTitleLabel, BorderLayout.CENTER);
        windowTitleBar.add(controls, BorderLayout.EAST);
        return windowTitleBar;
    }

    private void handleWindowCloseAction() {
        if (trayActive) {
            setVisible(false);
            setFeedback(Lang.text("Uygulama sistem tepsisinde arka planda çalışmaya devam ediyor.", "AgaBridge is still running in the system tray."));
        } else {
            shutdownAndExit();
        }
    }

    private void toggleMaximizeRestore() {
        if (!customMaximized) {
            normalBounds = getBounds();
            GraphicsConfiguration gc = getGraphicsConfiguration();
            Rectangle screen = gc != null ? gc.getBounds() : new Rectangle(Toolkit.getDefaultToolkit().getScreenSize());
            Insets insets = gc != null ? Toolkit.getDefaultToolkit().getScreenInsets(gc) : new Insets(0, 0, 0, 0);
            Rectangle usable = new Rectangle(
                    screen.x + insets.left,
                    screen.y + insets.top,
                    screen.width - insets.left - insets.right,
                    screen.height - insets.top - insets.bottom
            );
            setBounds(usable);
            customMaximized = true;
            rootPanel.setBorder(null);
        } else {
            customMaximized = false;
            rootPanel.setBorder(BorderFactory.createLineBorder(Theme.BORDER_SUBTLE, 1));
            if (normalBounds != null) {
                setBounds(normalBounds);
            }
        }
        if (maximizeBtn != null) {
            maximizeBtn.setRestoredState(customMaximized);
        }
        updateResizeHandlesVisibilityAndBounds();
        WindowsWindowHelper.applyMainWindowChrome(this, customMaximized);
        revalidate();
        repaint();
    }

    private JPanel buildWorkspace() {
        contentPanel = new KaroPages();
        contentPanel.setOpaque(false);

        homeView = new HomeView(
                () -> switchPage(PAGE_CLIPBOARD),
                () -> switchPage(PAGE_FILES),
                () -> switchPage(PAGE_NOTIFICATIONS),
                () -> switchPage(PAGE_SCREEN),
                () -> switchPage(PAGE_MOUSE),
                () -> switchPage(PAGE_GAMEPAD),
                () -> switchPage(PAGE_SETTINGS),
                transport::setMode,
                transport::regeneratePairing,
                this::copyToSystemClipboard,
                this::sendCurrentDesktopClipboard,
                this::confirmAndDisconnect,
                transport::sendMediaCommand
        );

        clipboardView = new ClipboardView(
                this::handleSendFromDesktop,
                this::copyToSystemClipboard,
                this::deleteClipboardItem,
                this::clearHistory,
                this::pullSystemClipboard
        );

        filesView = new FilesView(transport, this::setFeedback);
        filesView.setProgressListener(homeView::setTransfer);
        homeView.setChooseFileAction(() -> {
            switchPage(PAGE_FILES);
            filesView.openFileChooser();
        });
        notificationsView = new NotificationsView(
                this::copyToSystemClipboard,
                this::deleteNotificationItem,
                this::clearNotificationHistory
        );

        remoteMouseView = new RemoteMouseView(remoteMouseService, transport, this::setFeedback);
        screenMirrorView = new ScreenMirrorView(screenMirrorService, transport, this::setFeedback);

        remoteGamepadView = new RemoteGamepadView(
                remoteGamepadService,
                transport,
                currentSettings.showLatency(),
                this::handleLatencyToggleChanged,
                this::setFeedback
        );

        settingsView = new SettingsView(currentSettings, this::handleSaveSettings, this::setFeedback, () -> {
            List<java.awt.Image> icons = AppLogo.createWindowIcons();
            setIconImages(icons);
            screenMirrorView.refreshIcons(icons);
            AppLogo.refreshLauncher();
            if (trayBridge != null) trayBridge.refreshAccentIcon();
        });

        contentPanel.add(homeView, PAGE_HOME);
        contentPanel.add(clipboardView, PAGE_CLIPBOARD);
        contentPanel.add(filesView, PAGE_FILES);
        contentPanel.add(notificationsView, PAGE_NOTIFICATIONS);
        contentPanel.add(screenMirrorView, PAGE_SCREEN);
        contentPanel.add(remoteMouseView, PAGE_MOUSE);
        contentPanel.add(remoteGamepadView, PAGE_GAMEPAD);
        contentPanel.add(settingsView, PAGE_SETTINGS);

        return contentPanel;
    }

    private void buildFeedback() {
        feedbackLabel = Karo.label("", Theme.FONT_BODY, Theme.TEXT_PRIMARY);
        feedbackLabel.putClientProperty("html.disable", true);
        feedbackBox = new RoundedPanel(18, Theme.BG_CARD_ALT, Theme.BORDER, new BorderLayout());
        feedbackBox.setBorder(new EmptyBorder(11, 18, 11, 18));
        feedbackBox.add(feedbackLabel);
        feedbackBox.setVisible(false);
        getLayeredPane().add(feedbackBox, JLayeredPane.POPUP_LAYER);
        feedbackTimer = new Timer(4200, e -> feedbackBox.setVisible(false));
        feedbackTimer.setRepeats(false);
    }

    private void positionFeedback() {
        if (feedbackBox == null) return;
        Dimension d = feedbackBox.getPreferredSize();
        int w = Math.min(d.width, Math.max(200, getWidth() - 60));
        feedbackBox.setBounds((getWidth() - w) / 2, getHeight() - d.height - 26, w, d.height);
    }

    private void wireServices() {
        clipboardService.setMaxHistoryItems(currentSettings.maxHistoryItems());
        clipboardService.addHistoryListener(() -> SwingUtilities.invokeLater(this::refreshHistoryViews));
        clipboardService.addDesktopCopyListener(item -> SwingUtilities.invokeLater(() -> {
            if (transport.sendClipboard(item.content(), item.epochMs())) {
                clipboardService.markItemSynced(item);
            }
        }));
        refreshHistoryViews();
        clipboardService.setAutoMonitoring(currentSettings.autoSync());
        if (currentSettings.forwardDesktopNotifications()) {
            desktopNotificationMonitor.start();
        }
        desktopMediaService.start();

        transport.setScreenStreamHandler(screenMirrorService::handleIncomingStream);
        transport.addListener(new SyncTransport.Listener() {
            @Override
            public void onConnectionStateChanged(ConnectionState newState) {
                SwingUtilities.invokeLater(() -> renderConnectionState(newState));
            }

            @Override
            public void onMessageReceived(SyncMessage message) {
                if (message.type() == SyncMessage.Type.MOUSE_EVENT) {
                    remoteMouseService.handleMouseEvent(
                            message.payload(),
                            activity -> SwingUtilities.invokeLater(() -> remoteMouseView.recordActivity(activity))
                    );
                    return;
                }
                if (message.type() == SyncMessage.Type.KEY_EVENT) {
                    remoteMouseService.handleKeyEvent(
                            message.payload(),
                            remoteGamepadService.isEnabled(),
                            activity -> SwingUtilities.invokeLater(() -> remoteMouseView.recordActivity(activity))
                    );
                    return;
                }
                if (message.type() == SyncMessage.Type.GAMEPAD_EVENT) {
                    remoteGamepadService.handleGamepadEvent(
                            message.payload(),
                            status -> SwingUtilities.invokeLater(() -> setFeedback(status)),
                            snapshot -> SwingUtilities.invokeLater(() -> remoteGamepadView.updateSnapshot(snapshot))
                    );
                    return;
                }
                if (message.type() == SyncMessage.Type.FILE_START) {
                    filesView.handleIncomingStart(message.payload());
                    return;
                }
                if (message.type() == SyncMessage.Type.FILE_CHUNK) {
                    filesView.handleIncomingChunk(message.payload());
                    return;
                }
                if (message.type() == SyncMessage.Type.FILE_END) {
                    filesView.handleIncomingEnd(message.payload());
                    return;
                }
                if (message.type() == SyncMessage.Type.PONG) {
                    handlePongLatency(message.payload());
                    return;
                }
                if (message.type() == SyncMessage.Type.SCREEN_CONTROL) {
                    SwingUtilities.invokeLater(() -> screenMirrorView.handleRemoteControlMessage(message.payload()));
                    return;
                }
                SwingUtilities.invokeLater(() -> handleIncomingMessage(message));
            }

            @Override
            public void onTransportStatus(String statusMessage) {
                SwingUtilities.invokeLater(() -> setFeedback(statusMessage));
            }
        });
        pingTimer = new Timer(1500, e -> {
            if (currentSettings.showLatency() && transport.getState().connected()) {
                transport.sendPing(String.valueOf(System.nanoTime()));
            }
        });
        pingTimer.setRepeats(true);

        if (instanceCoordinator != null) {
            instanceCoordinator.start(
                    InstanceCoordinator.Mode.GUI,
                    () -> openAndSwitchTo(null),
                    null
            );
        }
        transport.start(currentSettings);

        addWindowListener(new WindowAdapter() {
            @Override
            public void windowOpened(WindowEvent e) {
                WindowsWindowHelper.applyMainWindowChrome(MainFrame.this, customMaximized);
                updateResizeHandlesVisibilityAndBounds();
            }

            @Override
            public void windowClosing(WindowEvent e) {
                if (trayActive) {
                    setVisible(false);
                    setFeedback(Lang.text("Uygulama sistem tepsisinde arka planda çalışmaya devam ediyor.", "AgaBridge is still running in the system tray."));
                } else {
                    shutdownAndExit();
                }
            }

            @Override
            public void windowClosed(WindowEvent e) {
                if (!trayActive) {
                    shutdownAndExit();
                }
            }
        });
    }

    private void shutdownAndExit() {
        if (!shuttingDown.compareAndSet(false, true)) {
            return;
        }
        if (pingTimer != null) {
            pingTimer.stop();
        }
        if (trayBridge != null) {
            trayBridge.dispose();
        }
        setVisible(false);
        dispose();
        desktopNotificationMonitor.stop();
        desktopMediaService.stop();
        clipboardService.shutdown();
        filesView.shutdown();
        screenMirrorView.shutdown();
        remoteMouseService.shutdown();
        remoteGamepadService.shutdown();
        transport.stop();
        if (instanceCoordinator != null) {
            instanceCoordinator.stop();
            instanceCoordinator.stopBackgroundServiceOnExit();
        }
        System.exit(0);
    }

    private void setupSystemTray() {
        trayBridge = new TrayBridge(
                this::openAndSwitchTo,
                this::copyHistoryItemFromTray,
                this::copyToSystemClipboard,
                () -> SwingUtilities.invokeLater(this::shutdownAndExit)
        );
        trayActive = trayBridge.start();
        if (trayActive) {
            trayBridge.updateClipboardHistory(clipboardService.getHistorySnapshot());
        }
    }

    private void copyHistoryItemFromTray(int index) {
        SwingUtilities.invokeLater(() -> {
            List<ClipboardItem> snapshot = clipboardService.getHistorySnapshot();
            if (index >= 0 && index < snapshot.size()) {
                copyToSystemClipboard(snapshot.get(index).content());
            }
        });
    }

    private void openAndSwitchTo(String page) {
        SwingUtilities.invokeLater(() -> {
            if (page != null) {
                switchPage(page);
            }
            if (!isVisible()) {
                setVisible(true);
            }
            setExtendedState(getExtendedState() & ~JFrame.ICONIFIED);
            WindowsWindowHelper.applyMainWindowChrome(this, customMaximized);
            WindowsWindowHelper.bringToForeground(this);
            toFront();
            requestFocus();
        });
    }

    void refreshLanguage() {
        // Keep live services, in-flight transfers, edits and the selected page intact.
        Lang.refresh(rootPanel);
        java.util.Arrays.setAll(PAGE_TITLES, i -> Lang.current(PAGE_TITLES[i]));
        int index = java.util.Arrays.asList(PAGES).indexOf(contentPanel.currentPage());
        pageTitleLabel.setText(index <= 0 ? "" : " /   " + PAGE_TITLES[index]);
        feedbackBox.setVisible(false);
        if (trayBridge != null) trayBridge.refreshLanguage();
        refreshHistoryViews();
        notificationsView.renderItems(notificationHistory);
        homeView.updatePhoneNotifications(notificationHistory);
        homeView.setUnread(unread);
        filesView.refreshOnZoom();
        screenMirrorView.refreshLanguage();
        remoteMouseView.refreshStateLabels();
        remoteGamepadView.refreshStateLabels();
        refreshConnectionLabels(transport.getState());
        rootPanel.revalidate();
        rootPanel.repaint();
    }

    private void switchPage(String page) {
        contentPanel.select(page);
        if (PAGE_NOTIFICATIONS.equals(page)) {
            unread = 0;
            homeView.setUnread(0);
        }
        if (feedbackBox != null) feedbackBox.setVisible(false);
        if (PAGE_HOME.equals(page)) homeView.showTiles();
        int index = java.util.Arrays.asList(PAGES).indexOf(page);
        pageTitleLabel.setText(index <= 0 ? "" : " /   " + PAGE_TITLES[index]);
    }

    private void renderConnectionState(ConnectionState incomingState) {
        // EDT invokeLater siralama kaymalarina karsi her zaman en guncel transport durumunu esas al.
        ConnectionState latest = transport.getState();
        ConnectionState state = latest != null ? latest : incomingState;
        refreshConnectionLabels(state);
        updateConnectionServices(state);
    }

    private void refreshConnectionLabels(ConnectionState state) {
        String listenError = transport.getListenError();
        boolean hasListenError = !state.connected() && listenError != null && !listenError.isBlank();

        // 1. Once gorunur arayuzu kesin olarak guncelle (yan servis hatalari UI'i bloklayamasin).
        connectedSummary = null;
        if (!state.connected()) {
            homeView.setBattery(-1);
        }
        if (state.connected()) {
            statusDotLabel.setForeground(Theme.SUCCESS);
            statusTextLabel.setForeground(Theme.SUCCESS);
            connectedSummary = state.mode() == agabridge.model.ConnectionMode.BLUETOOTH ? "Bluetooth" : "Wi-Fi";
            showBattery(transport.getPhoneBatteryPercent());
            if (!wasConnected || !currentSettings.showLatency()) {
                homeView.setLatency(-1, currentSettings.showLatency());
            }
            topDisconnectBtn.setVisible(true);
        } else if (hasListenError) {
            statusDotLabel.setForeground(Theme.DANGER);
            statusTextLabel.setForeground(Theme.DANGER);
            statusTextLabel.setText(Lang.text("Sunucu başlatılamadı", "Could not start server"));
            topDisconnectBtn.setVisible(false);
        } else {
            statusDotLabel.setForeground(Theme.WARNING);
            statusTextLabel.setForeground(Theme.TEXT_SECONDARY);
            statusTextLabel.setText(Lang.text("Bağlantı bekleniyor", "Waiting for connection"));
            topDisconnectBtn.setVisible(false);
        }

        String summary = state.connected() ? state.connectedDeviceName() : statusTextLabel.getText();
        statusPill.setToolTipText(state.connected() ? summary + " · " + Lang.text(state.mode().getLabel(), state.mode() == agabridge.model.ConnectionMode.QR_WIFI ? "Local network" : "Bluetooth") + " · AES-256" : summary);
        statusTextLabel.setToolTipText(statusPill.getToolTipText());
        updateResponsiveChrome();

        homeView.updateBluetoothStatus(
                transport.isBluetoothAvailable(),
                transport.getBluetoothStatus(),
                transport.getBluetoothAddress()
        );
        homeView.renderConnectionState(state, hasListenError ? listenError : "");

        if (trayBridge != null) {
            String title = state.connected() ? Lang.text("Bağlı: ", "Connected: ") + state.connectedDeviceName()
                    : hasListenError ? Lang.text("Port hatası", "Port error") : statusTextLabel.getText();
            trayBridge.setToolTip("AgaBridge — " + title);
            trayBridge.setConnectionStatus(state.connected(), title);
        }
    }

    private void updateConnectionServices(ConnectionState state) {
        if (state.connected()) {
            try {
                desktopMediaService.pushCurrentStateNow();
            } catch (Exception ignored) {
            }
            if (!wasConnected) {
                try {
                    flushPendingDesktopItems();
                    transport.sendMouseState(remoteMouseService.isEnabled());
                    transport.sendGamepadState(remoteGamepadService.isEnabled());
                } catch (Exception ignored) {
                }
            }
            if (currentSettings.showLatency()) {
                latencyPillWanted = true;
                updateLatencyPillVisibility();
                if (pingTimer != null) {
                    pingTimer.start();
                }
                transport.sendPing(String.valueOf(System.nanoTime()));
            } else {
                latencyPillWanted = false;
                latencyPill.setVisible(false);
                if (pingTimer != null) {
                    pingTimer.stop();
                }
            }
            try {
                screenMirrorView.onConnected(state.mode());
            } catch (Exception ignored) {
            }
        } else {
            latencyPillWanted = false;
            latencyPill.setVisible(false);
            latencyLabel.setText("-- ms");
            if (pingTimer != null) {
                pingTimer.stop();
            }
            remoteGamepadView.updateLatency(-1, currentSettings.showLatency());
            homeView.setLatency(-1, currentSettings.showLatency());
            try {
                screenMirrorView.onDisconnected();
            } catch (Exception ignored) {
            }
            if (wasConnected) {
                remoteMouseView.setControlEnabledFromSystem(false);
                remoteGamepadView.setControlEnabledFromSystem(false);
                filesView.cancelIncomingTransfers();
            }
        }
        wasConnected = state.connected();
    }

    private void handlePongLatency(String payload) {
        if (payload == null || payload.isBlank()) {
            return;
        }
        try {
            long sentNano = Long.parseLong(payload.trim());
            double rttMs = Math.max(0.1, (System.nanoTime() - sentNano) / 1_000_000.0);
            SwingUtilities.invokeLater(() -> {
                if (!currentSettings.showLatency() || !transport.getState().connected()) {
                    return;
                }
                latencyPillWanted = true;
                updateLatencyPillVisibility();
                latencyLabel.setText(String.format(Locale.US, "%.1f ms", rttMs));
                latencyLabel.setForeground(rttMs <= 15.0 ? Theme.SUCCESS : (rttMs <= 45.0 ? Theme.WARNING : Theme.DANGER));
                remoteGamepadView.updateLatency(rttMs, true);
                homeView.setLatency(rttMs, true);
            });
        } catch (NumberFormatException ignored) {
        }
    }

    private void handleLatencyToggleChanged(boolean showLatency) {
        AppSettings updated = currentSettings.withShowLatency(showLatency);
        settingsView.applySettings(updated);
        handleSaveSettings(updated);
    }

    private void flushPendingDesktopItems() {
        List<ClipboardItem> pending = clipboardService.getUnsyncedDesktopItemsChronological();
        if (pending.isEmpty()) {
            return;
        }
        int syncedCount = 0;
        for (ClipboardItem item : pending) {
            if (transport.sendClipboard(item.content(), item.epochMs())) {
                clipboardService.markItemSynced(item);
                syncedCount++;
            } else {
                break;
            }
        }
        if (syncedCount > 0) {
            setFeedback(Lang.text("Bağlantı kuruldu; bekleyen ", "Connected. Sent ") + syncedCount + Lang.text(" pano öğesi saat sırasıyla gönderildi.", " clipboard items in chronological order."));
        }
    }

    private void refreshHistoryViews() {
        List<ClipboardItem> snapshot = clipboardService.getHistorySnapshot();
        homeView.updateLatestItem(snapshot.isEmpty() ? null : snapshot.get(0));
        clipboardView.renderItems(snapshot);
        if (trayBridge != null) {
            trayBridge.updateClipboardHistory(snapshot);
        }
    }

    private void handleSendFromDesktop(String text) {
        ClipboardItem item = clipboardService.addItem(text, Source.DESKTOP, System.currentTimeMillis(), false);
        if (item != null && transport.sendClipboard(item.content(), item.epochMs())) {
            clipboardService.markItemSynced(item);
        }
    }

    private void handleIncomingMessage(SyncMessage message) {
        if (message.type() == SyncMessage.Type.CLIP_TEXT) {
            clipboardService.addItem(message.payload(), Source.PHONE, message.timestampEpochMs(), true);
            try {
                clipboardService.writeSystemText(message.payload());
                setFeedback(message.senderDevice() + Lang.text(" cihazından gelen metin masaüstü panosuna kopyalandı.", " sent text to the desktop clipboard."));
            } catch (Exception ex) {
                setFeedback(message.senderDevice() + Lang.text(" cihazından pano verisi alındı.", " sent clipboard data."));
            }
        } else if (message.type() == SyncMessage.Type.NOTIFICATION) {
            DesktopNotificationService.ParsedNotification parsed = currentSettings.notifyOnReceive()
                    ? DesktopNotificationService.showFromSyncMessage(message, trayBridge)
                    : DesktopNotificationService.parse(message);
            addNotificationRecord(new NotificationItem(
                    parsed.app(),
                    parsed.title(),
                    parsed.body(),
                    parsed.kind(),
                    NotificationItem.Source.PHONE,
                    message.timestampEpochMs() > 0 ? message.timestampEpochMs() : System.currentTimeMillis()
            ));
            setFeedback(parsed.title() + ": " + parsed.body());
        } else if (message.type() == SyncMessage.Type.BATTERY_STATE) {
            showBattery(transport.getPhoneBatteryPercent());
        } else if (message.type() == SyncMessage.Type.MEDIA_COMMAND) {
            desktopMediaService.handleCommand(message.payload());
        } else if (message.type() == SyncMessage.Type.MEDIA_STATE) {
            handleIncomingPhoneMediaState(message.payload());
        }
    }

    private void handleIncomingPhoneMediaState(String rawJson) {
        if (homeView == null || rawJson == null) {
            return;
        }
        String trimmed = rawJson.trim();
        boolean active = trimmed.contains("\"active\":true");
        boolean playing = trimmed.contains("\"playing\":true");
        boolean artKeep = trimmed.contains("\"artKeep\":true");
        String title = extractJsonField(trimmed, "title");
        String artist = extractJsonField(trimmed, "artist");
        String album = extractJsonField(trimmed, "album");
        String player = extractJsonField(trimmed, "player");
        long durationMs = extractJsonLong(trimmed, "durationMs");
        long positionMs = extractJsonLong(trimmed, "positionMs");
        String artB64 = extractJsonField(trimmed, "artB64");
        homeView.updatePhoneMedia(active, playing, title, artist, album, player, durationMs, positionMs, artB64, artKeep);
    }

    private static long extractJsonLong(String json, String key) {
        String needle = "\"" + key + "\":";
        int start = json.indexOf(needle);
        if (start < 0) {
            return 0L;
        }
        start += needle.length();
        int end = start;
        while (end < json.length() && (Character.isDigit(json.charAt(end)) || (end == start && json.charAt(end) == '-'))) {
            end++;
        }
        if (end <= start) {
            return 0L;
        }
        try {
            return Long.parseLong(json.substring(start, end));
        } catch (NumberFormatException ignored) {
            return 0L;
        }
    }

    private static String extractJsonField(String json, String key) {
        String needle = "\"" + key + "\":\"";
        int start = json.indexOf(needle);
        if (start < 0) {
            return "";
        }
        start += needle.length();
        StringBuilder sb = new StringBuilder();
        for (int i = start; i < json.length(); i++) {
            char c = json.charAt(i);
            if (c == '"') {
                return sb.toString();
            }
            if (c == '\\' && i + 1 < json.length()) {
                char next = json.charAt(++i);
                switch (next) {
                    case '"', '\\', '/' -> sb.append(next);
                    case 'n' -> sb.append('\n');
                    case 'r' -> sb.append('\r');
                    case 't' -> sb.append('\t');
                    case 'u' -> {
                        if (i + 4 < json.length()) {
                            try {
                                sb.append((char) Integer.parseInt(json.substring(i + 1, i + 5), 16));
                                i += 4;
                            } catch (NumberFormatException ignored) {
                            }
                        }
                    }
                    default -> sb.append(next);
                }
            } else {
                sb.append(c);
            }
        }
        return sb.toString();
    }

    private void addNotificationRecord(NotificationItem item) {
        if (item == null) {
            return;
        }
        notificationHistory.add(0, item);
        if (item.source() == NotificationItem.Source.PHONE && !(isFocused() && notificationsView.isShowing())) {
            unread = Math.min(50, unread + 1);
            homeView.setUnread(unread);
        }
        while (notificationHistory.size() > 50) {
            notificationHistory.remove(notificationHistory.size() - 1);
        }
        if (notificationsView != null) {
            notificationsView.renderItems(new java.util.ArrayList<>(notificationHistory));
        }
        if (homeView != null) {
            homeView.updatePhoneNotifications(new java.util.ArrayList<>(notificationHistory));
        }
    }

    private void deleteNotificationItem(int index) {
        if (index >= 0 && index < notificationHistory.size()) {
            notificationHistory.remove(index);
            notificationsView.renderItems(new java.util.ArrayList<>(notificationHistory));
            if (homeView != null) {
                homeView.updatePhoneNotifications(new java.util.ArrayList<>(notificationHistory));
            }
        }
    }

    private void clearNotificationHistory() {
        notificationHistory.clear();
        unread = 0;
        homeView.setUnread(0);
        notificationsView.renderItems(java.util.Collections.emptyList());
        if (homeView != null) {
            homeView.updatePhoneNotifications(java.util.Collections.emptyList());
        }
        setFeedback(Lang.text("Bildirim geçmişi temizlendi.", "Notification history cleared."));
    }

    private void handleSaveSettings(AppSettings updated) {
        this.currentSettings = updated;
        clipboardService.setMaxHistoryItems(updated.maxHistoryItems());
        clipboardService.setAutoMonitoring(updated.autoSync());
        if (updated.forwardDesktopNotifications()) {
            desktopNotificationMonitor.start();
        } else {
            desktopNotificationMonitor.stop();
        }
        remoteGamepadView.setShowLatency(updated.showLatency());
        homeView.setLatency(-1, updated.showLatency());
        if (updated.showLatency() && transport.getState().connected()) {
            latencyPillWanted = true;
            updateLatencyPillVisibility();
            pingTimer.start();
            transport.sendPing(String.valueOf(System.nanoTime()));
        } else {
            latencyPillWanted = false;
            updateLatencyPillVisibility();
            pingTimer.stop();
        }
        transport.updateSettings(updated);
        try {
            settingsStore.save(updated);
            setFeedback(Lang.text("Ayarlar diske kaydedildi (", "Settings saved (") + updated.deviceName() + ", port " + updated.port() + ").");
        } catch (IOException ex) {
            setFeedback(Lang.text("Ayarlar uygulandı ancak dosyaya yazılamadı: ", "Settings applied but could not be saved: ") + ex.getMessage());
        }
    }

    private void deleteClipboardItem(int index) {
        if (clipboardService.deleteAt(index)) {
            setFeedback(Lang.text("Seçili pano öğesi silindi.", "Clipboard item deleted."));
        }
    }

    private void clearHistory() {
        clipboardService.clear();
        setFeedback(Lang.text("Tüm pano geçmişi temizlendi.", "Clipboard history cleared."));
    }

    private void pullSystemClipboard(JTextArea targetArea) {
        try {
            clipboardService.readSystemText().ifPresentOrElse(text -> {
                targetArea.setText(text);
                setFeedback(Lang.text("Sistem panosundaki metin çekildi.", "Text retrieved from clipboard."));
            }, () -> setFeedback(Lang.text("Sistem panosunda okunabilir metin bulunamadı.", "No readable text on the clipboard.")));
        } catch (Exception ex) {
            setFeedback(Lang.text("Sistem panosuna erişilemedi: ", "Cannot access clipboard: ") + ex.getMessage());
        }
    }

    private void copyToSystemClipboard(String text) {
        try {
            clipboardService.writeSystemText(text);
            setFeedback(Lang.text("Metin masaüstü panosuna kopyalandı.", "Copied to desktop clipboard."));
        } catch (Exception ex) {
            setFeedback(Lang.text("Panoya kopyalanamadı: ", "Could not copy: ") + ex.getMessage());
        }
    }

    private void confirmAndDisconnect() {
        JDialog dialog = new JDialog(this, Lang.text("Bağlantıyı Kes", "Disconnect"), true);
        dialog.setUndecorated(true);
        dialog.setBackground(Theme.BG_WORKSPACE);

        JPanel root = new JPanel(new BorderLayout(0, 14));
        root.setBackground(Theme.BG_WORKSPACE);
        root.setBorder(BorderFactory.createCompoundBorder(
                BorderFactory.createLineBorder(Theme.BORDER, 1),
                new EmptyBorder(18, 22, 18, 22)
        ));

        JLabel message = new JLabel(Lang.text("Tekrar bağlanmak için telefonunu kullanman gerekecek.", "Use your phone to reconnect."));
        message.setFont(Theme.FONT_BODY);
        message.setForeground(Theme.TEXT_SECONDARY);

        JPanel actions = new JPanel(new FlowLayout(FlowLayout.RIGHT, 8, 0));
        actions.setOpaque(false);

        StyledButton cancelBtn = new StyledButton(Lang.text("İptal", "Cancel"), Theme.BG_CARD, Theme.BG_CARD_ALT, Theme.TEXT_PRIMARY, 10, Theme.FONT_BODY_BOLD);
        cancelBtn.addActionListener(e -> dialog.dispose());

        StyledButton confirmBtn = new StyledButton(Lang.text("Bağlantıyı kes", "Disconnect"), Theme.DANGER_HOVER, Theme.DANGER_HOVER.darker(), Theme.TEXT_PRIMARY, 10, Theme.FONT_BODY_BOLD);
        confirmBtn.addActionListener(e -> {
            dialog.dispose();
            transport.disconnect();
        });

        actions.add(cancelBtn);
        actions.add(confirmBtn);

        root.add(Karo.hero(Lang.text("Bağlantıyı kes", "Disconnect"), Lang.text("Telefonunla veri paylaşımı duracak.", "Sharing with your phone will stop."), "pair"), BorderLayout.NORTH);
        root.add(message, BorderLayout.CENTER);
        root.add(actions, BorderLayout.SOUTH);

        dialog.setContentPane(root);
        dialog.pack();
        dialog.setLocationRelativeTo(this);
        dialog.addWindowListener(new WindowAdapter() {
            @Override
            public void windowOpened(WindowEvent e) {
                WindowsWindowHelper.applyDarkPopupChrome(dialog);
            }
        });
        dialog.setVisible(true);
    }

    private void setFeedback(String message) {
        if (!SwingUtilities.isEventDispatchThread()) {
            SwingUtilities.invokeLater(() -> setFeedback(message));
            return;
        }
        if (feedbackBox == null || !isShowing() || message == null || message.isBlank()) return;
        feedbackLabel.setText(message);
        positionFeedback();
        feedbackBox.setVisible(true);
        feedbackTimer.restart();
        feedbackLabel.setToolTipText(message);
    }

    private void installResizeHandler() {
        JLayeredPane layered = getLayeredPane();
        int[] dirs = {
                Cursor.N_RESIZE_CURSOR,
                Cursor.S_RESIZE_CURSOR,
                Cursor.W_RESIZE_CURSOR,
                Cursor.E_RESIZE_CURSOR,
                Cursor.NW_RESIZE_CURSOR,
                Cursor.NE_RESIZE_CURSOR,
                Cursor.SW_RESIZE_CURSOR,
                Cursor.SE_RESIZE_CURSOR
        };
        for (int dir : dirs) {
            ResizeHandle handle = new ResizeHandle(dir);
            resizeHandles.add(handle);
            layered.add(handle, JLayeredPane.DRAG_LAYER);
        }
        addComponentListener(new ComponentAdapter() {
            @Override
            public void componentResized(ComponentEvent e) {
                updateResizeHandlesVisibilityAndBounds();
                updateResponsiveChrome();
            }

            @Override
            public void componentShown(ComponentEvent e) {
                updateResizeHandlesVisibilityAndBounds();
                updateResponsiveChrome();
            }
        });
        updateResizeHandlesVisibilityAndBounds();
    }

    private void updateResizeHandlesVisibilityAndBounds() {
        if (resizeHandles.isEmpty()) {
            return;
        }
        int w = getLayeredPane().getWidth();
        int h = getLayeredPane().getHeight();
        if (w <= 0 || h <= 0) {
            w = getWidth();
            h = getHeight();
        }
        boolean show = !customMaximized;
        final int edge = 7;
        final int topEdge = 5;
        final int corner = 14;
        final int topRightCorner = 8;
        final int bottomRightCorner = 16;

        for (ResizeHandle handle : resizeHandles) {
            handle.setVisible(show);
            if (!show) {
                continue;
            }
            switch (handle.cursorType) {
                case Cursor.N_RESIZE_CURSOR ->
                        handle.setBounds(corner, 0, Math.max(0, w - corner - topRightCorner), topEdge);
                case Cursor.S_RESIZE_CURSOR ->
                        handle.setBounds(corner, Math.max(0, h - edge), Math.max(0, w - corner - bottomRightCorner), edge);
                case Cursor.W_RESIZE_CURSOR ->
                        handle.setBounds(0, corner, edge, Math.max(0, h - corner * 2));
                case Cursor.E_RESIZE_CURSOR ->
                        handle.setBounds(Math.max(0, w - edge), topRightCorner, edge, Math.max(0, h - topRightCorner - bottomRightCorner));
                case Cursor.NW_RESIZE_CURSOR ->
                        handle.setBounds(0, 0, corner, corner);
                case Cursor.NE_RESIZE_CURSOR ->
                        handle.setBounds(Math.max(0, w - topRightCorner), 0, topRightCorner, topRightCorner);
                case Cursor.SW_RESIZE_CURSOR ->
                        handle.setBounds(0, Math.max(0, h - corner), corner, corner);
                case Cursor.SE_RESIZE_CURSOR ->
                        handle.setBounds(Math.max(0, w - bottomRightCorner), Math.max(0, h - bottomRightCorner), bottomRightCorner, bottomRightCorner);
                default -> {
                }
            }
        }
    }

    /**
     * Pencere kenar ve koselerinde gorunmez tutamac: Windows ve Linux (X11/Wayland)
     * uzerinde ic bilesenlerle cakismadan kesin ve akici yeniden boyutlandirma saglar.
     */
    private final class ResizeHandle extends JComponent {
        final int cursorType;
        private Point pressScreen;
        private Rectangle startBounds;
        private long lastResizeMs = 0L;
        private boolean hovered = false;

        ResizeHandle(int cursorType) {
            this.cursorType = cursorType;
            setOpaque(false);
            setCursor(Cursor.getPredefinedCursor(cursorType));

            MouseAdapter ma = new MouseAdapter() {
                @Override
                public void mouseEntered(MouseEvent e) {
                    hovered = true;
                    if (cursorType == Cursor.SE_RESIZE_CURSOR) {
                        repaint();
                    }
                }

                @Override
                public void mouseExited(MouseEvent e) {
                    hovered = false;
                    if (cursorType == Cursor.SE_RESIZE_CURSOR) {
                        repaint();
                    }
                }

                @Override
                public void mousePressed(MouseEvent e) {
                    if (customMaximized || !SwingUtilities.isLeftMouseButton(e)) {
                        return;
                    }
                    pressScreen = e.getLocationOnScreen();
                    startBounds = MainFrame.this.getBounds();
                    lastResizeMs = 0L;
                    e.consume();
                }

                @Override
                public void mouseDragged(MouseEvent e) {
                    if (pressScreen == null || startBounds == null || customMaximized) {
                        return;
                    }
                    long now = System.currentTimeMillis();
                    if (now - lastResizeMs < 8L) {
                        return;
                    }
                    lastResizeMs = now;
                    applyDragResize(e.getLocationOnScreen());
                    e.consume();
                }

                @Override
                public void mouseReleased(MouseEvent e) {
                    if (pressScreen != null && startBounds != null && !customMaximized) {
                        applyDragResize(e.getLocationOnScreen());
                    }
                    pressScreen = null;
                    startBounds = null;
                }
            };
            addMouseListener(ma);
            addMouseMotionListener(ma);
        }

        private void applyDragResize(Point cur) {
            int dx = cur.x - pressScreen.x;
            int dy = cur.y - pressScreen.y;
            Rectangle r = new Rectangle(startBounds);
            Dimension min = MainFrame.this.getMinimumSize();

            if (cursorType == Cursor.E_RESIZE_CURSOR
                    || cursorType == Cursor.NE_RESIZE_CURSOR
                    || cursorType == Cursor.SE_RESIZE_CURSOR) {
                r.width = Math.max(min.width, startBounds.width + dx);
            }
            if (cursorType == Cursor.S_RESIZE_CURSOR
                    || cursorType == Cursor.SE_RESIZE_CURSOR
                    || cursorType == Cursor.SW_RESIZE_CURSOR) {
                r.height = Math.max(min.height, startBounds.height + dy);
            }
            if (cursorType == Cursor.W_RESIZE_CURSOR
                    || cursorType == Cursor.NW_RESIZE_CURSOR
                    || cursorType == Cursor.SW_RESIZE_CURSOR) {
                int newW = Math.max(min.width, startBounds.width - dx);
                r.x = startBounds.x + (startBounds.width - newW);
                r.width = newW;
            }
            if (cursorType == Cursor.N_RESIZE_CURSOR
                    || cursorType == Cursor.NE_RESIZE_CURSOR
                    || cursorType == Cursor.NW_RESIZE_CURSOR) {
                int newH = Math.max(min.height, startBounds.height - dy);
                r.y = startBounds.y + (startBounds.height - newH);
                r.height = newH;
            }
            if (!r.equals(MainFrame.this.getBounds())) {
                MainFrame.this.setBounds(r);
                MainFrame.this.validate();
                Toolkit.getDefaultToolkit().sync();
            }
        }

        @Override
        protected void paintComponent(Graphics g) {
            if (cursorType != Cursor.SE_RESIZE_CURSOR) {
                return;
            }
            Graphics2D g2 = (Graphics2D) g.create();
            g2.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
            g2.setColor(hovered ? Theme.TEXT_SECONDARY : Theme.BORDER);
            g2.setStroke(new BasicStroke(1.3f, BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND));
            int w = getWidth();
            int h = getHeight();
            g2.drawLine(w - 11, h - 4, w - 4, h - 11);
            g2.drawLine(w - 7, h - 4, w - 4, h - 7);
            g2.dispose();
        }
    }

    private static final class WindowControlButton extends JButton {
        enum Kind {
            MINIMIZE,
            MAXIMIZE,
            CLOSE
        }

        private final Kind kind;
        private boolean hovered = false;
        private boolean restoredState = false;

        WindowControlButton(Kind kind, String tooltip) {
            this.kind = kind;
            setToolTipText(tooltip);
            setPreferredSize(new Dimension(40, 36));
            setMinimumSize(new Dimension(40, 36));
            setFocusPainted(false);
            setBorderPainted(false);
            setContentAreaFilled(false);
            setOpaque(false);
            setCursor(Cursor.getPredefinedCursor(Cursor.HAND_CURSOR));
            addMouseListener(new MouseAdapter() {
                @Override
                public void mouseEntered(MouseEvent e) {
                    hovered = true;
                    repaint();
                }

                @Override
                public void mouseExited(MouseEvent e) {
                    hovered = false;
                    repaint();
                }
            });
        }

        void setRestoredState(boolean restoredState) {
            this.restoredState = restoredState;
            repaint();
        }

        @Override
        protected void paintComponent(Graphics g) {
            Graphics2D g2 = (Graphics2D) g.create();
            g2.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
            g2.setRenderingHint(RenderingHints.KEY_STROKE_CONTROL, RenderingHints.VALUE_STROKE_PURE);

            int w = getWidth();
            int h = getHeight();
            if (hovered) {
                g2.setColor(kind == Kind.CLOSE ? new Color(190, 38, 46, 210) : Theme.CONTROL_HOVER);
                g2.fillOval(4, 2, w - 8, h - 4);
            }

            g2.setColor(hovered && kind == Kind.CLOSE ? Color.WHITE : (hovered ? Theme.TEXT_PRIMARY : Theme.TEXT_SECONDARY));
            g2.setStroke(new BasicStroke(1.35f, BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND));
            int cx = w / 2;
            int cy = h / 2;

            switch (kind) {
                case MINIMIZE -> g2.drawLine(cx - 5, cy + 1, cx + 5, cy + 1);
                case MAXIMIZE -> {
                    if (restoredState) {
                        g2.drawRoundRect(cx - 5, cy - 2, 7, 7, 2, 2);
                        g2.drawLine(cx - 2, cy - 5, cx + 4, cy - 5);
                        g2.drawLine(cx + 4, cy - 5, cx + 4, cy + 1);
                    } else {
                        g2.drawRoundRect(cx - 4, cy - 4, 8, 8, 2, 2);
                    }
                }
                case CLOSE -> {
                    g2.drawLine(cx - 4, cy - 4, cx + 4, cy + 4);
                    g2.drawLine(cx + 4, cy - 4, cx - 4, cy + 4);
                }
            }
            g2.dispose();
        }
    }

    private void sendCurrentDesktopClipboard() {
        try {
            clipboardService.readSystemText().ifPresentOrElse(text -> {
                if (text.isBlank()) {
                    setFeedback(Lang.text("Masaüstü panosu boş.", "Desktop clipboard is empty."));
                    return;
                }
                handleSendFromDesktop(text);
                setFeedback(Lang.text("Masaüstü panosu gönderildi.", "Desktop clipboard sent."));
            }, () -> setFeedback(Lang.text("Masaüstü panosunda metin bulunamadı.", "No text on desktop clipboard.")));
        } catch (Exception ex) {
            setFeedback(Lang.text("Pano okunamadı: ", "Cannot read clipboard: ") + ex.getMessage());
        }
    }

    private void adjustZoom(int deltaPercent) {
        applyZoomPercent(currentZoomPercent + deltaPercent, true);
    }

    private void applyZoomPercent(int zoomPercent, boolean persist) {
        int clamped = UiZoom.clampPercent(zoomPercent);
        this.currentZoomPercent = clamped;
        UiZoom.apply(rootPanel, clamped);

        float scale = Theme.getScale();
        rootPanel.revalidate();
        rootPanel.repaint();
        updateResponsiveChrome();
        if (homeView != null) {
            homeView.refreshResponsiveLayout();
        }
        if (clipboardView != null) {
            clipboardView.renderItems(clipboardService.getHistorySnapshot());
        }
        if (filesView != null) {
            filesView.refreshOnZoom();
        }
        if (notificationsView != null) {
            notificationsView.renderItems(notificationHistory);
        }

        if (persist) {
            this.currentSettings = currentSettings.withUiZoomPercent(clamped);
            settingsView.applySettings(currentSettings);
            persistUiPreference(Lang.text("Görünüm ölçeği: %", "Zoom: %") + clamped);
        }
    }

    private void updateResponsiveChrome() {
        int winW = getWidth();
        if (winW <= 0) {
            return;
        }
        float scale = Math.max(0.85f, Theme.getScale());
        boolean compact = winW < 810 * scale;
        brandButton.setText(compact ? "" : "AgaBridge");
        statusTextLabel.setVisible(!compact);
        statusDotLabel.setToolTipText(statusPill.getToolTipText());
        int maxWidth = Math.round(205 * scale);
        statusTextLabel.setPreferredSize(null);
        Dimension d = statusTextLabel.getPreferredSize();
        if (d.width > maxWidth) statusTextLabel.setPreferredSize(new Dimension(maxWidth, d.height));
        topDisconnectBtn.setText(compact ? Lang.text("Kes", "Disconnect") : Lang.text("Bağlantıyı kes", "Disconnect"));
        positionFeedback();
        updateLatencyPillVisibility();
    }

    private void updateLatencyPillVisibility() {
        latencyPill.setVisible(latencyPillWanted && getWidth() >= Theme.scaled(700));
    }

    private void showPages() {
        JPopupMenu popup = buildPagesPopup();
        popup.show(pagesButton, pagesButton.getWidth() - popup.getPreferredSize().width, pagesButton.getHeight() + 5);
    }

    private JPopupMenu buildPagesPopup() {
        JPopupMenu popup = new JPopupMenu();
        popup.setBackground(Theme.BG_SHELL);
        popup.setBorder(new EmptyBorder(10, 10, 10, 10));
        JPanel grid = Karo.panel(new java.awt.GridLayout(4, 2, 8, 8));
        String[] icons = {"mark", "clip", "files", "alerts", "screen", "mouse", "game", "tune"};
        for (int i = 0; i < PAGES.length; i++) {
            String page = PAGES[i];
            String icon = icons[i];
            JButton item = chromeButton(PAGE_TITLES[i], PAGE_TITLES[i] + "  ·  Ctrl+" + (i+1), () -> {
                popup.setVisible(false);
                switchPage(page);
            });
            item.setHorizontalAlignment(JButton.LEFT);
            item.setIcon(new javax.swing.Icon() {
                public int getIconWidth() { return Theme.scaled(32); }
                public int getIconHeight() { return Theme.scaled(34); }
                public void paintIcon(Component c, Graphics g, int x, int y) {
                    Karo.paintArt((Graphics2D)g, icon, x, y, getIconWidth()-4, getIconHeight());
                }
            });
            grid.add(item);
        }
        popup.add(grid);
        return popup;
    }

    private void toggleAlwaysOnTopPref() {
        setAlwaysOnTopPref(!alwaysOnTopPref, true);
    }

    private void setAlwaysOnTopPref(boolean enabled, boolean persist) {
        this.alwaysOnTopPref = enabled;
        try {
            setAlwaysOnTop(enabled);
        } catch (SecurityException ignored) {
        }
        if (persist) {
            this.currentSettings = currentSettings.withAlwaysOnTop(enabled);
            settingsView.applySettings(currentSettings);
            persistUiPreference(enabled ? Lang.text("Pencere her zaman üstte sabitlendi.", "Always on top enabled.") : Lang.text("Her zaman üstte sabitlemesi kapatıldı.", "Always on top disabled."));
        }
    }

    private void persistUiPreference(String feedbackMsg) {
        try {
            settingsStore.save(currentSettings);
        } catch (IOException ignored) {
        }
        if (feedbackMsg != null && !feedbackMsg.isBlank()) {
            setFeedback(feedbackMsg);
        }
    }

    private void showViewMenu() {
        if (viewMenuBtn == null) {
            return;
        }
        JPopupMenu popup = buildDarkViewPopup();
        popup.show(viewMenuBtn, viewMenuBtn.getWidth()-popup.getPreferredSize().width, viewMenuBtn.getHeight() + 4);
    }

    private JPopupMenu buildDarkViewPopup() {
        JPopupMenu popup = new JPopupMenu();
        popup.setBackground(Theme.BG_CARD);
        popup.setBorder(BorderFactory.createCompoundBorder(
                BorderFactory.createLineBorder(Theme.BORDER, 1),
                new EmptyBorder(6, 6, 6, 6)
        ));

        JPanel stack = new JPanel();
        stack.setBackground(Theme.BG_CARD);
        stack.setLayout(new BoxLayout(stack, BoxLayout.Y_AXIS));

        stack.add(Karo.hero(Lang.text("Görünüm", "View"), "", "tune"));
        stack.add(new PopupRow(Lang.text("Yakınlaştır  (%", "Zoom in  (%") + currentZoomPercent + ")", "Ctrl +", false, false, () -> {
            popup.setVisible(false);
            adjustZoom(UiZoom.STEP_PERCENT);
        }));
        stack.add(new PopupRow(Lang.text("Uzaklaştır", "Zoom out"), "Ctrl -", false, false, () -> {
            popup.setVisible(false);
            adjustZoom(-UiZoom.STEP_PERCENT);
        }));
        stack.add(new PopupRow(Lang.text("Varsayılan Boyut (%100)", "Default size (100%)"), "Ctrl 0", false, false, () -> {
            popup.setVisible(false);
            applyZoomPercent(100, true);
        }));

        stack.add(buildPopupSeparator());

        stack.add(new PopupRow(Lang.text("Sayfalar", "Pages"), "Ctrl+B", false, false, () -> {
            popup.setVisible(false);
            showPages();
        }));
        stack.add(new PopupRow(Lang.text("Her Zaman Üstte", "Always on top"), "Ctrl+T", true, alwaysOnTopPref, () -> {
            popup.setVisible(false);
            toggleAlwaysOnTopPref();
        }));

        stack.add(buildPopupSeparator());

        stack.add(new PopupRow(Lang.text("Komut Paleti...", "Command palette..."), "Ctrl+K", false, false, () -> {
            popup.setVisible(false);
            openCommandPalette();
        }));

        for (Component row : stack.getComponents()) {
            if (row instanceof JComponent entry) entry.setAlignmentX(Component.LEFT_ALIGNMENT);
        }
        popup.add(stack);
        return popup;
    }

    private JPanel buildPopupSeparator() {
        JPanel wrap = new JPanel(new BorderLayout());
        wrap.setOpaque(false);
        wrap.setBorder(new EmptyBorder(5, 6, 5, 6));
        wrap.setMaximumSize(new Dimension(Integer.MAX_VALUE, 11));
        JPanel line = new JPanel();
        line.setBackground(Theme.BORDER_SUBTLE);
        line.setPreferredSize(new Dimension(0, 1));
        wrap.add(line, BorderLayout.CENTER);
        return wrap;
    }

    private void openCommandPalette() {
        List<ActionItem> items = new ArrayList<>();
        for (int i = 0; i < PAGES.length; i++) {
            String page = PAGES[i];
            String shortcut = PAGE_SETTINGS.equals(page) ? "Ctrl+8 / Ctrl+," : "Ctrl+" + (i + 1);
            items.add(new ActionItem(PAGE_TITLES[i], Lang.text("Sayfa", "Page"), shortcut, () -> switchPage(page)));
        }

        items.add(new ActionItem(Lang.text("Görünümü Yakınlaştır (+%10)", "Zoom in (+10%)"), Lang.text("Görünüm", "View"), "Ctrl++", () -> adjustZoom(UiZoom.STEP_PERCENT)));
        items.add(new ActionItem(Lang.text("Görünümü Uzaklaştır (-%10)", "Zoom out (-10%)"), Lang.text("Görünüm", "View"), "Ctrl+-", () -> adjustZoom(-UiZoom.STEP_PERCENT)));
        items.add(new ActionItem(Lang.text("Görünüm Varsayılan (%100)", "Default zoom (100%)"), Lang.text("Görünüm", "View"), "Ctrl+0", () -> applyZoomPercent(100, true)));
        items.add(new ActionItem(Lang.text("Sayfalar", "Pages"), Lang.text("Görünüm", "View"), "Ctrl+B", this::showPages));
        items.add(new ActionItem(alwaysOnTopPref ? Lang.text("Her Zaman Üstte: Kapat", "Always on top: Off") : Lang.text("Her Zaman Üstte: Aç", "Always on top: On"), Lang.text("Pencere", "Window"), "Ctrl+T", this::toggleAlwaysOnTopPref));

        items.add(new ActionItem(Lang.text("Masaüstü Panosunu Gönder", "Send desktop clipboard"), Lang.text("Aksiyon", "Action"), "", this::sendCurrentDesktopClipboard));
        items.add(new ActionItem(Lang.text("Yeni QR / Eşleştirme Kodu Oluştur", "Generate new QR / pairing code"), Lang.text("Bağlantı", "Connection"), "", transport::regeneratePairing));
        if (transport.getState().connected()) {
            items.add(new ActionItem(Lang.text("Aktif Bağlantıyı Kes", "Disconnect device"), Lang.text("Bağlantı", "Connection"), "", this::confirmAndDisconnect));
        }

        CommandPaletteDialog.showPalette(this, items);
    }

    private void installKeyboardShortcuts() {
        InputMap im = rootPanel.getInputMap(JComponent.WHEN_IN_FOCUSED_WINDOW);
        ActionMap am = rootPanel.getActionMap();
        int ctrl = InputEvent.CTRL_DOWN_MASK;

        bindKey(im, am, KeyStroke.getKeyStroke(KeyEvent.VK_EQUALS, ctrl), "zoomInEq", () -> adjustZoom(UiZoom.STEP_PERCENT));
        bindKey(im, am, KeyStroke.getKeyStroke(KeyEvent.VK_PLUS, ctrl), "zoomInPlus", () -> adjustZoom(UiZoom.STEP_PERCENT));
        bindKey(im, am, KeyStroke.getKeyStroke(KeyEvent.VK_ADD, ctrl), "zoomInNum", () -> adjustZoom(UiZoom.STEP_PERCENT));
        bindKey(im, am, KeyStroke.getKeyStroke(KeyEvent.VK_MINUS, ctrl), "zoomOut", () -> adjustZoom(-UiZoom.STEP_PERCENT));
        bindKey(im, am, KeyStroke.getKeyStroke(KeyEvent.VK_SUBTRACT, ctrl), "zoomOutNum", () -> adjustZoom(-UiZoom.STEP_PERCENT));
        bindKey(im, am, KeyStroke.getKeyStroke(KeyEvent.VK_0, ctrl), "zoomReset", () -> applyZoomPercent(100, true));
        bindKey(im, am, KeyStroke.getKeyStroke(KeyEvent.VK_NUMPAD0, ctrl), "zoomResetNum", () -> applyZoomPercent(100, true));

        for (int i = 0; i < PAGES.length; i++) {
            final String targetPage = PAGES[i];
            bindKey(im, am, KeyStroke.getKeyStroke(KeyEvent.VK_1 + i, ctrl), "page_" + i, () -> switchPage(targetPage));
            bindKey(im, am, KeyStroke.getKeyStroke(KeyEvent.VK_NUMPAD1 + i, ctrl), "pageNum_" + i, () -> switchPage(targetPage));
        }

        bindKey(im, am, KeyStroke.getKeyStroke(KeyEvent.VK_COMMA, ctrl), "pageSettingsComma", () -> switchPage(PAGE_SETTINGS));
        bindKey(im, am, KeyStroke.getKeyStroke(KeyEvent.VK_B, ctrl), "showPages", this::showPages);
        bindKey(im, am, KeyStroke.getKeyStroke(KeyEvent.VK_T, ctrl), "toggleOnTop", this::toggleAlwaysOnTopPref);
        bindKey(im, am, KeyStroke.getKeyStroke(KeyEvent.VK_K, ctrl), "commandPalette", this::openCommandPalette);
    }

    private static void bindKey(InputMap im, ActionMap am, KeyStroke ks, String id, Runnable r) {
        im.put(ks, id);
        am.put(id, new AbstractAction() {
            @Override
            public void actionPerformed(ActionEvent e) {
                r.run();
            }
        });
    }

    private static final class PopupRow extends JPanel {
        private boolean hovered = false;

        PopupRow(String title, String shortcut, boolean checkable, boolean checked, Runnable onClick) {
            setOpaque(false);
            setLayout(new BorderLayout(16, 0));
            setBorder(new EmptyBorder(7, 10, 7, 10));
            setCursor(Cursor.getPredefinedCursor(Cursor.HAND_CURSOR));
            setMaximumSize(new Dimension(Integer.MAX_VALUE, Math.max(34, Theme.scaled(38))));

            JPanel left = new JPanel(new FlowLayout(FlowLayout.LEFT, 8, 0));
            left.setOpaque(false);

            JComponent mark = new JComponent() {
                @Override
                protected void paintComponent(Graphics g) {
                    if (!checkable || !checked) {
                        return;
                    }
                    Graphics2D g2 = (Graphics2D) g.create();
                    g2.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
                    g2.setColor(Theme.ACCENT);
                    g2.setStroke(new BasicStroke(1.8f, BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND));
                    int cy = getHeight() / 2;
                    g2.drawLine(2, cy, 5, cy + 3);
                    g2.drawLine(5, cy + 3, 11, cy - 4);
                    g2.dispose();
                }
            };
            mark.setPreferredSize(new Dimension(checkable ? 14 : 0, 16));

            JLabel titleLbl = new JLabel(title);
            titleLbl.setFont(Theme.FONT_SMALL);
            titleLbl.setForeground(Theme.TEXT_PRIMARY);

            if (checkable) {
                left.add(mark);
            }
            left.add(titleLbl);
            add(left, BorderLayout.WEST);

            if (shortcut != null && !shortcut.isBlank()) {
                JLabel keyLbl = new JLabel(shortcut);
                keyLbl.setFont(Theme.FONT_SMALL);
                keyLbl.setForeground(Theme.TEXT_MUTED);
                add(keyLbl, BorderLayout.EAST);
            }

            addMouseListener(new MouseAdapter() {
                @Override
                public void mouseClicked(MouseEvent e) {
                    if (onClick != null) {
                        onClick.run();
                    }
                }

                @Override
                public void mouseEntered(MouseEvent e) {
                    hovered = true;
                    repaint();
                }

                @Override
                public void mouseExited(MouseEvent e) {
                    hovered = false;
                    repaint();
                }
            });
        }

        @Override
        protected void paintComponent(Graphics g) {
            if (hovered) {
                Graphics2D g2 = (Graphics2D) g.create();
                g2.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
                g2.setColor(Theme.BG_CARD_ALT);
                g2.fillRoundRect(0, 0, getWidth(), getHeight(), 8, 8);
                g2.dispose();
            }
            super.paintComponent(g);
        }
    }
}
