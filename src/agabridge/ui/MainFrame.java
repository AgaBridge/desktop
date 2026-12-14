package agabridge.ui;

import agabridge.model.AppSettings;
import agabridge.model.ClipboardItem;
import agabridge.model.ClipboardItem.Source;
import agabridge.model.ConnectionMode;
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
import agabridge.ui.RailIconButton.IconType;
import java.awt.BasicStroke;
import java.awt.BorderLayout;
import java.awt.CardLayout;
import java.awt.Color;
import java.awt.Component;
import java.awt.Cursor;
import java.awt.Dimension;
import java.awt.FlowLayout;
import java.awt.Graphics;
import java.awt.Graphics2D;
import java.awt.GraphicsConfiguration;
import java.awt.Image;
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
import javax.swing.JScrollPane;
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

    private RailIconButton homeRailBtn;
    private RailIconButton clipboardRailBtn;
    private RailIconButton filesRailBtn;
    private RailIconButton notificationsRailBtn;
    private RailIconButton screenRailBtn;
    private RailIconButton mouseRailBtn;
    private RailIconButton gamepadRailBtn;
    private RailIconButton settingsRailBtn;

    private CardLayout contentCards;
    private JPanel contentPanel;

    private final List<RailIconButton> railButtons = new ArrayList<>();
    private JPanel leftRailPanel;
    private SidebarToggleButton sidebarToggleBtn;
    private JPanel windowTitleBar;
    private JPanel titleLogoSlot;
    private TitleMenuButton viewMenuBtn;
    private RoundedPanel titleZoomPill;
    private JLabel titleZoomLabel;
    private JLabel footerTransportLabel;
    private JLabel footerZoomLabel;
    private JLabel paletteHintLabel;
    private int currentZoomPercent = 100;
    private boolean sidebarExpanded = false;
    private boolean userPrefersSidebarExpanded = false;
    private boolean autoCollapsedSidebar = false;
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
        setSize(980, 660);
        setMinimumSize(new Dimension(640, 520));
        setLocationRelativeTo(null);
        setBackground(Theme.BG_SHELL);
        setIconImages(AppLogo.createWindowIcons());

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

        JPanel bodyPanel = new JPanel(new BorderLayout());
        bodyPanel.setBackground(Theme.BG_SHELL);
        bodyPanel.add(buildLeftRail(), BorderLayout.WEST);
        bodyPanel.add(buildMainShell(), BorderLayout.CENTER);

        rootPanel.add(buildWindowTitleBar(), BorderLayout.NORTH);
        rootPanel.add(bodyPanel, BorderLayout.CENTER);

        installResizeHandler();
        wireServices();
        installKeyboardShortcuts();
        setAlwaysOnTopPref(currentSettings.alwaysOnTop(), false);
        setSidebarExpanded(currentSettings.sidebarExpanded(), false);
        applyZoomPercent(currentSettings.uiZoomPercent(), false);
        switchPage(PAGE_HOME);
    }

    public boolean shouldStartVisible() {
        return !(trayActive && (forceStartMinimized || currentSettings.startMinimized()));
    }

    private JPanel buildLeftRail() {
        leftRailPanel = new JPanel(new BorderLayout());
        leftRailPanel.setBackground(Theme.BG_SHELL);
        leftRailPanel.setPreferredSize(new Dimension(60, 0));

        JPanel topIcons = new JPanel();
        topIcons.setOpaque(false);
        topIcons.setLayout(new BoxLayout(topIcons, BoxLayout.Y_AXIS));
        topIcons.setBorder(new EmptyBorder(4, 10, 12, 10));

        homeRailBtn = new RailIconButton(IconType.HOME, "Ana Merkez");
        homeRailBtn.setAlignmentX(Component.LEFT_ALIGNMENT);
        homeRailBtn.addActionListener(e -> switchPage(PAGE_HOME));

        clipboardRailBtn = new RailIconButton(IconType.CLIPBOARD, "Panolar");
        clipboardRailBtn.setAlignmentX(Component.LEFT_ALIGNMENT);
        clipboardRailBtn.addActionListener(e -> switchPage(PAGE_CLIPBOARD));

        filesRailBtn = new RailIconButton(IconType.FILES, "Dosya Aktarımı");
        filesRailBtn.setAlignmentX(Component.LEFT_ALIGNMENT);
        filesRailBtn.addActionListener(e -> switchPage(PAGE_FILES));

        notificationsRailBtn = new RailIconButton(IconType.NOTIFICATIONS, "Bildirimler");
        notificationsRailBtn.setAlignmentX(Component.LEFT_ALIGNMENT);
        notificationsRailBtn.addActionListener(e -> switchPage(PAGE_NOTIFICATIONS));

        screenRailBtn = new RailIconButton(IconType.SCREEN, "Ekran Yansıtma");
        screenRailBtn.setAlignmentX(Component.LEFT_ALIGNMENT);
        screenRailBtn.addActionListener(e -> switchPage(PAGE_SCREEN));

        mouseRailBtn = new RailIconButton(IconType.MOUSE, "Uzak Fare");
        mouseRailBtn.setAlignmentX(Component.LEFT_ALIGNMENT);
        mouseRailBtn.addActionListener(e -> switchPage(PAGE_MOUSE));

        gamepadRailBtn = new RailIconButton(IconType.GAMEPAD, "Oyun Kolu");
        gamepadRailBtn.setAlignmentX(Component.LEFT_ALIGNMENT);
        gamepadRailBtn.addActionListener(e -> switchPage(PAGE_GAMEPAD));

        railButtons.clear();
        railButtons.add(homeRailBtn);
        railButtons.add(clipboardRailBtn);
        railButtons.add(filesRailBtn);
        railButtons.add(notificationsRailBtn);
        railButtons.add(screenRailBtn);
        railButtons.add(mouseRailBtn);
        railButtons.add(gamepadRailBtn);

        topIcons.add(homeRailBtn);
        topIcons.add(Box.createVerticalStrut(6));
        topIcons.add(clipboardRailBtn);
        topIcons.add(Box.createVerticalStrut(6));
        topIcons.add(filesRailBtn);
        topIcons.add(Box.createVerticalStrut(6));
        topIcons.add(notificationsRailBtn);
        topIcons.add(Box.createVerticalStrut(6));
        topIcons.add(screenRailBtn);
        topIcons.add(Box.createVerticalStrut(6));
        topIcons.add(mouseRailBtn);
        topIcons.add(Box.createVerticalStrut(6));
        topIcons.add(gamepadRailBtn);

        JPanel bottomIcons = new JPanel();
        bottomIcons.setOpaque(false);
        bottomIcons.setLayout(new BoxLayout(bottomIcons, BoxLayout.Y_AXIS));
        bottomIcons.setBorder(new EmptyBorder(12, 10, 14, 10));

        sidebarToggleBtn = new SidebarToggleButton();
        sidebarToggleBtn.setAlignmentX(Component.LEFT_ALIGNMENT);
        sidebarToggleBtn.addActionListener(e -> toggleSidebarExpanded());

        settingsRailBtn = new RailIconButton(IconType.SETTINGS, "Ayarlar");
        settingsRailBtn.setAlignmentX(Component.LEFT_ALIGNMENT);
        settingsRailBtn.addActionListener(e -> switchPage(PAGE_SETTINGS));
        railButtons.add(settingsRailBtn);

        bottomIcons.add(sidebarToggleBtn);
        bottomIcons.add(Box.createVerticalStrut(8));
        bottomIcons.add(settingsRailBtn);

        ScrollablePanel topScrollWrap = new ScrollablePanel(new BorderLayout());
        topScrollWrap.add(topIcons, BorderLayout.NORTH);

        JScrollPane railScroll = new JScrollPane(topScrollWrap);
        railScroll.setOpaque(false);
        railScroll.getViewport().setOpaque(false);
        ModernScrollBarUI.styleScrollPane(railScroll, false);
        railScroll.getVerticalScrollBar().setPreferredSize(new Dimension(4, 0));

        leftRailPanel.add(railScroll, BorderLayout.CENTER);
        leftRailPanel.add(bottomIcons, BorderLayout.SOUTH);
        return leftRailPanel;
    }

    private JPanel buildWindowTitleBar() {
        windowTitleBar = new JPanel(new BorderLayout());
        windowTitleBar.setBackground(Theme.BG_SHELL);
        windowTitleBar.setPreferredSize(new Dimension(0, 38));

        JPanel leftWrap = new JPanel(new FlowLayout(FlowLayout.LEFT, 0, 0));
        leftWrap.setOpaque(false);

        JPanel brandGrip = new JPanel(new FlowLayout(FlowLayout.LEFT, 0, 0));
        brandGrip.setOpaque(false);

        titleLogoSlot = new JPanel(new BorderLayout());
        titleLogoSlot.setOpaque(false);
        titleLogoSlot.setPreferredSize(new Dimension(60, 38));
        final Image logoImg = AppLogo.createTrayIconImage(48, 48);
        JComponent logoView = new JComponent() {
            @Override
            protected void paintComponent(Graphics g) {
                Graphics2D g2 = (Graphics2D) g.create();
                g2.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BICUBIC);
                g2.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
                int size = Theme.scaled(22);
                int x = (getWidth() - size) / 2;
                int y = (getHeight() - size) / 2;
                g2.drawImage(logoImg, x, y, size, size, null);
                g2.dispose();
            }
        };
        titleLogoSlot.add(logoView, BorderLayout.CENTER);

        JLabel appLabel = new JLabel("AgaBridge");
        appLabel.setFont(Theme.FONT_SMALL_BOLD);
        appLabel.setForeground(Theme.TEXT_SECONDARY);
        appLabel.setBorder(new EmptyBorder(0, 2, 0, 8));

        brandGrip.add(titleLogoSlot);
        brandGrip.add(appLabel);

        viewMenuBtn = new TitleMenuButton("Görünüm");
        viewMenuBtn.setToolTipText("Görünüm, yakınlaştırma ve pencere seçenekleri");
        viewMenuBtn.addActionListener(e -> showViewMenu());

        titleZoomPill = new RoundedPanel(10, Theme.BG_CARD, Theme.BORDER, new FlowLayout(FlowLayout.CENTER, 8, 2));
        titleZoomPill.setCursor(Cursor.getPredefinedCursor(Cursor.HAND_CURSOR));
        titleZoomPill.setToolTipText("Varsayılan boyuta (%100) dön (Ctrl+0)");
        titleZoomLabel = new JLabel("%100");
        titleZoomLabel.setFont(Theme.FONT_SMALL);
        titleZoomLabel.setForeground(Theme.ACCENT);
        titleZoomPill.add(titleZoomLabel);
        titleZoomPill.setVisible(false);
        MouseAdapter resetZoomClick = new MouseAdapter() {
            @Override
            public void mouseClicked(MouseEvent e) {
                applyZoomPercent(100, true);
            }
        };
        titleZoomPill.addMouseListener(resetZoomClick);
        titleZoomLabel.addMouseListener(resetZoomClick);

        leftWrap.add(brandGrip);
        leftWrap.add(viewMenuBtn);
        leftWrap.add(Box.createHorizontalStrut(6));
        leftWrap.add(titleZoomPill);

        JPanel controls = new JPanel(new FlowLayout(FlowLayout.RIGHT, 0, 0));
        controls.setOpaque(false);

        WindowControlButton minBtn = new WindowControlButton(WindowControlButton.Kind.MINIMIZE, "Simge Durumuna Küçült");
        minBtn.addActionListener(e -> setExtendedState(getExtendedState() | JFrame.ICONIFIED));

        maximizeBtn = new WindowControlButton(WindowControlButton.Kind.MAXIMIZE, "Büyüt / Küçült");
        maximizeBtn.addActionListener(e -> toggleMaximizeRestore());

        WindowControlButton closeBtn = new WindowControlButton(
                WindowControlButton.Kind.CLOSE,
                trayActive ? "Tepsiye Gizle" : "Kapat"
        );
        closeBtn.addActionListener(e -> handleWindowCloseAction());

        controls.add(minBtn);
        controls.add(maximizeBtn);
        controls.add(closeBtn);

        MouseAdapter dragHandler = new MouseAdapter() {
            private Point pressScreen;
            private Point startOrigin;
            private boolean systemMoveActive = false;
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
                }
            }

            @Override
            public void mouseReleased(MouseEvent e) {
                pressScreen = null;
                startOrigin = null;
                systemMoveActive = false;
            }

            @Override
            public void mouseDragged(MouseEvent e) {
                if (systemMoveActive || pressScreen == null || startOrigin == null || !SwingUtilities.isLeftMouseButton(e)) {
                    return;
                }
                Point curScreen = e.getLocationOnScreen();
                int dx = curScreen.x - pressScreen.x;
                int dy = curScreen.y - pressScreen.y;
                if (Math.abs(dx) < 3 && Math.abs(dy) < 3) {
                    return;
                }

                if (customMaximized && normalBounds != null) {
                    float ratioX = (float) curScreen.x / Math.max(1, getWidth());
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

                if (X11WindowMover.startSystemMoveResize(MainFrame.this, X11WindowMover.DIR_MOVE)
                        || WindowsWindowHelper.startSystemMove(MainFrame.this)) {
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
        windowTitleBar.addMouseListener(dragHandler);
        windowTitleBar.addMouseMotionListener(dragHandler);
        brandGrip.addMouseListener(dragHandler);
        brandGrip.addMouseMotionListener(dragHandler);

        windowTitleBar.add(leftWrap, BorderLayout.WEST);
        windowTitleBar.add(controls, BorderLayout.EAST);
        return windowTitleBar;
    }

    private void handleWindowCloseAction() {
        if (trayActive) {
            setVisible(false);
            setFeedback("Uygulama sistem tepsisinde arka planda çalışmaya devam ediyor.");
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

    private JPanel buildMainShell() {
        JPanel shell = new JPanel(new BorderLayout());
        shell.setBackground(Theme.BG_SHELL);

        shell.add(buildCurvedWorkspace(), BorderLayout.CENTER);
        shell.add(buildStatusFooter(), BorderLayout.SOUTH);
        return shell;
    }

    private JPanel buildWorkspaceHeader() {
        JPanel wrap = new JPanel(new BorderLayout());
        wrap.setOpaque(false);

        JPanel bar = new JPanel(new BorderLayout(12, 0));
        bar.setOpaque(false);
        bar.setBorder(new EmptyBorder(12, 22, 10, 18));

        pageTitleLabel = new JLabel("Ana Merkez");
        pageTitleLabel.setFont(Theme.FONT_TITLE);
        pageTitleLabel.setForeground(Theme.TEXT_PRIMARY);
        pageTitleLabel.setMinimumSize(new Dimension(0, 0));

        JPanel right = new JPanel(new FlowLayout(FlowLayout.RIGHT, 8, 0));
        right.setOpaque(false);

        latencyPill = new RoundedPanel(14, Theme.BG_INPUT, Theme.BORDER_SUBTLE, new FlowLayout(FlowLayout.LEFT, 8, 4));
        latencyLabel = new JLabel("-- ms");
        latencyLabel.setFont(Theme.FONT_SMALL);
        latencyLabel.setForeground(Theme.TEXT_SECONDARY);
        latencyPill.add(latencyLabel);
        latencyPill.setVisible(false);

        statusPill = new RoundedPanel(14, Theme.WARNING_BG, Theme.WARNING, new FlowLayout(FlowLayout.LEFT, 6, 4));
        statusDotLabel = new JLabel("●");
        statusDotLabel.setFont(Theme.FONT_SMALL);
        statusTextLabel = new JLabel("Bağlantı bekleniyor");
        statusTextLabel.setFont(Theme.FONT_SMALL);
        statusPill.add(statusDotLabel);
        statusPill.add(statusTextLabel);

        topDisconnectBtn = new StyledButton(
                "Bağlantıyı Kes",
                new Color(44, 21, 25),
                new Color(68, 27, 33),
                Theme.DANGER,
                14,
                Theme.FONT_SMALL,
                new Color(239, 68, 68, 120)
        );
        topDisconnectBtn.setMinHeight(24);
        topDisconnectBtn.setMargin(new Insets(4, 10, 4, 10));
        topDisconnectBtn.setVisible(false);
        topDisconnectBtn.addActionListener(e -> confirmAndDisconnect());

        right.add(latencyPill);
        right.add(statusPill);
        right.add(topDisconnectBtn);

        bar.add(pageTitleLabel, BorderLayout.CENTER);
        bar.add(right, BorderLayout.EAST);

        JPanel dividerWrap = new JPanel(new BorderLayout());
        dividerWrap.setOpaque(false);
        dividerWrap.setBorder(new EmptyBorder(0, 16, 0, 16));
        JPanel hairline = new JPanel();
        hairline.setBackground(Theme.BORDER_SUBTLE);
        hairline.setPreferredSize(new Dimension(0, 1));
        dividerWrap.add(hairline, BorderLayout.CENTER);

        wrap.add(bar, BorderLayout.CENTER);
        wrap.add(dividerWrap, BorderLayout.SOUTH);
        return wrap;
    }

    private JPanel buildCurvedWorkspace() {
        JPanel marginWrap = new JPanel(new BorderLayout());
        marginWrap.setOpaque(false);
        marginWrap.setBorder(new EmptyBorder(4, 0, 4, 12));

        RoundedPanel workspaceCard = new RoundedPanel(28, Theme.BG_WORKSPACE, Theme.BORDER, new BorderLayout());

        contentCards = new CardLayout();
        contentPanel = new JPanel(contentCards);
        contentPanel.setOpaque(false);

        homeView = new HomeView(
                () -> switchPage(PAGE_CLIPBOARD),
                () -> switchPage(PAGE_FILES),
                () -> switchPage(PAGE_NOTIFICATIONS),
                () -> switchPage(PAGE_SCREEN),
                () -> switchPage(PAGE_MOUSE),
                () -> switchPage(PAGE_GAMEPAD),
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

        settingsView = new SettingsView(currentSettings, this::handleSaveSettings, this::setFeedback);

        contentPanel.add(homeView, PAGE_HOME);
        contentPanel.add(clipboardView, PAGE_CLIPBOARD);
        contentPanel.add(filesView, PAGE_FILES);
        contentPanel.add(notificationsView, PAGE_NOTIFICATIONS);
        contentPanel.add(screenMirrorView, PAGE_SCREEN);
        contentPanel.add(remoteMouseView, PAGE_MOUSE);
        contentPanel.add(remoteGamepadView, PAGE_GAMEPAD);
        contentPanel.add(settingsView, PAGE_SETTINGS);

        workspaceCard.add(buildWorkspaceHeader(), BorderLayout.NORTH);
        workspaceCard.add(contentPanel, BorderLayout.CENTER);
        marginWrap.add(workspaceCard, BorderLayout.CENTER);
        return marginWrap;
    }

    private JPanel buildStatusFooter() {
        JPanel footer = new JPanel(new BorderLayout(12, 0));
        footer.setBackground(Theme.BG_SHELL);
        footer.setBorder(new EmptyBorder(4, 12, 8, 16));

        feedbackLabel = new JLabel("Hazır.");
        feedbackLabel.setFont(Theme.FONT_SMALL);
        feedbackLabel.setForeground(Theme.TEXT_MUTED);
        feedbackLabel.setMinimumSize(new Dimension(0, 0));

        JPanel rightMeta = new JPanel(new FlowLayout(FlowLayout.RIGHT, 10, 0));
        rightMeta.setOpaque(false);

        footerTransportLabel = new JLabel("Beklemede · AES-256");
        footerTransportLabel.setFont(Theme.FONT_SMALL);
        footerTransportLabel.setForeground(Theme.TEXT_MUTED);

        footerZoomLabel = new JLabel("%100");
        footerZoomLabel.setFont(Theme.FONT_SMALL);
        footerZoomLabel.setForeground(Theme.TEXT_SECONDARY);
        footerZoomLabel.setCursor(Cursor.getPredefinedCursor(Cursor.HAND_CURSOR));
        footerZoomLabel.setToolTipText("Görünüm menüsünü aç (Yakınlaştırma: Ctrl +/-/0)");
        footerZoomLabel.addMouseListener(new MouseAdapter() {
            @Override
            public void mouseClicked(MouseEvent e) {
                showViewMenuAtFooter();
            }
        });

        paletteHintLabel = new JLabel("Ctrl+K Komutlar");
        paletteHintLabel.setFont(Theme.FONT_SMALL);
        paletteHintLabel.setForeground(Theme.TEXT_SECONDARY);
        paletteHintLabel.setCursor(Cursor.getPredefinedCursor(Cursor.HAND_CURSOR));
        paletteHintLabel.setToolTipText("Hızlı komut paletini aç (Ctrl+K)");
        paletteHintLabel.addMouseListener(new MouseAdapter() {
            @Override
            public void mouseClicked(MouseEvent e) {
                openCommandPalette();
            }
        });

        rightMeta.add(footerTransportLabel);
        rightMeta.add(new JLabel("·") {{
            setFont(Theme.FONT_SMALL);
            setForeground(Theme.BORDER);
        }});
        rightMeta.add(footerZoomLabel);
        rightMeta.add(new JLabel("·") {{
            setFont(Theme.FONT_SMALL);
            setForeground(Theme.BORDER);
        }});
        rightMeta.add(paletteHintLabel);

        footer.add(feedbackLabel, BorderLayout.CENTER);
        footer.add(rightMeta, BorderLayout.EAST);
        return footer;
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
                    setFeedback("Uygulama sistem tepsisinde arka planda çalışmaya devam ediyor.");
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

    private void switchPage(String page) {
        contentCards.show(contentPanel, page);
        homeRailBtn.setActive(PAGE_HOME.equals(page));
        clipboardRailBtn.setActive(PAGE_CLIPBOARD.equals(page));
        filesRailBtn.setActive(PAGE_FILES.equals(page));
        notificationsRailBtn.setActive(PAGE_NOTIFICATIONS.equals(page));
        screenRailBtn.setActive(PAGE_SCREEN.equals(page));
        mouseRailBtn.setActive(PAGE_MOUSE.equals(page));
        gamepadRailBtn.setActive(PAGE_GAMEPAD.equals(page));
        settingsRailBtn.setActive(PAGE_SETTINGS.equals(page));

        switch (page) {
            case PAGE_HOME -> pageTitleLabel.setText("Ana Merkez");
            case PAGE_CLIPBOARD -> pageTitleLabel.setText("Panolar");
            case PAGE_FILES -> pageTitleLabel.setText("Dosya Aktarımı");
            case PAGE_NOTIFICATIONS -> pageTitleLabel.setText("Bildirimler");
            case PAGE_SCREEN -> pageTitleLabel.setText("Ekran Yansıtma");
            case PAGE_MOUSE -> pageTitleLabel.setText("Uzak Fare");
            case PAGE_GAMEPAD -> pageTitleLabel.setText("Oyun Kolu");
            case PAGE_SETTINGS -> pageTitleLabel.setText("Ayarlar");
            default -> pageTitleLabel.setText("AgaBridge");
        }
    }

    private void renderConnectionState(ConnectionState incomingState) {
        // EDT invokeLater siralama kaymalarina karsi her zaman en guncel transport durumunu esas al.
        ConnectionState latest = transport.getState();
        ConnectionState state = latest != null ? latest : incomingState;
        String listenError = transport.getListenError();
        boolean hasListenError = !state.connected() && listenError != null && !listenError.isBlank();

        // 1. Once gorunur arayuzu kesin olarak guncelle (yan servis hatalari UI'i bloklayamasin).
        if (state.connected()) {
            statusPill.setBackground(Theme.SUCCESS_BG);
            statusPill.setBorderColor(Theme.SUCCESS);
            statusDotLabel.setForeground(Theme.SUCCESS);
            statusTextLabel.setForeground(Theme.SUCCESS);
            statusTextLabel.setText("Bağlı: " + state.connectedDeviceName());
            topDisconnectBtn.setVisible(true);
        } else if (hasListenError) {
            statusPill.setBackground(Theme.DANGER_BG);
            statusPill.setBorderColor(Theme.DANGER);
            statusDotLabel.setForeground(Theme.DANGER);
            statusTextLabel.setForeground(Theme.DANGER);
            statusTextLabel.setText("Sunucu başlatılamadı");
            topDisconnectBtn.setVisible(false);
        } else {
            statusPill.setBackground(Theme.WARNING_BG);
            statusPill.setBorderColor(Theme.WARNING);
            statusDotLabel.setForeground(Theme.WARNING);
            statusTextLabel.setForeground(Theme.WARNING);
            statusTextLabel.setText("Bağlantı bekleniyor");
            topDisconnectBtn.setVisible(false);
        }

        if (footerTransportLabel != null) {
            if (state.connected()) {
                footerTransportLabel.setText((state.mode() == ConnectionMode.BLUETOOTH ? "Bluetooth" : "Wi-Fi") + " · AES-256");
                footerTransportLabel.setForeground(Theme.SUCCESS);
            } else if (hasListenError) {
                footerTransportLabel.setText("Port Hatası");
                footerTransportLabel.setForeground(Theme.DANGER);
            } else {
                footerTransportLabel.setText("Beklemede · " + state.mode().getLabel());
                footerTransportLabel.setForeground(Theme.TEXT_MUTED);
            }
        }

        homeView.updateBluetoothStatus(
                transport.isBluetoothAvailable(),
                transport.getBluetoothStatus(),
                transport.getBluetoothAddress()
        );
        homeView.renderConnectionState(state, hasListenError ? listenError : "");

        // 2. Yan servisler ve ilk baglanti senkronizasyonu.
        if (state.connected()) {
            try {
                if (trayBridge != null) {
                    trayBridge.setToolTip("AgaBridge — Bağlı: " + state.connectedDeviceName());
                    trayBridge.setConnectionStatus(true, "Bağlı: " + state.connectedDeviceName());
                }
            } catch (Exception ignored) {
            }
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
            try {
                if (trayBridge != null) {
                    trayBridge.setToolTip(hasListenError ? "AgaBridge — Port hatası" : "AgaBridge — Bağlantı bekleniyor");
                    trayBridge.setConnectionStatus(false, hasListenError ? "Port hatası" : "Bağlantı bekleniyor");
                }
            } catch (Exception ignored) {
            }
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
            setFeedback("Bağlantı kuruldu; bekleyen " + syncedCount + " pano öğesi saat sırasıyla gönderildi.");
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
                setFeedback(message.senderDevice() + " cihazından gelen metin masaüstü panosuna kopyalandı.");
            } catch (Exception ex) {
                setFeedback(message.senderDevice() + " cihazından pano verisi alındı.");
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
        notificationsView.renderItems(java.util.Collections.emptyList());
        if (homeView != null) {
            homeView.updatePhoneNotifications(java.util.Collections.emptyList());
        }
        setFeedback("Bildirim geçmişi temizlendi.");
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
            setFeedback("Ayarlar diske kaydedildi (" + updated.deviceName() + ", port " + updated.port() + ").");
        } catch (IOException ex) {
            setFeedback("Ayarlar uygulandı ancak dosyaya yazılamadı: " + ex.getMessage());
        }
    }

    private void deleteClipboardItem(int index) {
        if (clipboardService.deleteAt(index)) {
            setFeedback("Seçili pano öğesi silindi.");
        }
    }

    private void clearHistory() {
        clipboardService.clear();
        setFeedback("Tüm pano geçmişi temizlendi.");
    }

    private void pullSystemClipboard(JTextArea targetArea) {
        try {
            clipboardService.readSystemText().ifPresentOrElse(text -> {
                targetArea.setText(text);
                setFeedback("Sistem panosundaki metin çekildi.");
            }, () -> setFeedback("Sistem panosunda okunabilir metin bulunamadı."));
        } catch (Exception ex) {
            setFeedback("Sistem panosuna erişilemedi: " + ex.getMessage());
        }
    }

    private void copyPairingCode(String code) {
        try {
            clipboardService.writeSystemText(code);
            setFeedback("Eşleştirme kodu panoya kopyalandı: " + code);
        } catch (Exception ex) {
            setFeedback("Kod kopyalanamadı: " + ex.getMessage());
        }
    }

    private void copyToSystemClipboard(String text) {
        try {
            clipboardService.writeSystemText(text);
            setFeedback("Metin masaüstü panosuna kopyalandı.");
        } catch (Exception ex) {
            setFeedback("Panoya kopyalanamadı: " + ex.getMessage());
        }
    }

    private void confirmAndDisconnect() {
        JDialog dialog = new JDialog(this, "Bağlantıyı Kes", true);
        dialog.setUndecorated(true);
        dialog.setBackground(Theme.BG_WORKSPACE);

        JPanel root = new JPanel(new BorderLayout(0, 14));
        root.setBackground(Theme.BG_WORKSPACE);
        root.setBorder(BorderFactory.createCompoundBorder(
                BorderFactory.createLineBorder(Theme.BORDER, 1),
                new EmptyBorder(18, 22, 18, 22)
        ));

        JLabel title = new JLabel("Bağlantıyı Kes");
        title.setFont(Theme.FONT_SECTION);
        title.setForeground(Theme.TEXT_PRIMARY);

        JLabel message = new JLabel("Telefon bağlantısını kesmek istediğine emin misin?");
        message.setFont(Theme.FONT_BODY);
        message.setForeground(Theme.TEXT_SECONDARY);

        JPanel body = new JPanel();
        body.setOpaque(false);
        body.setLayout(new BoxLayout(body, BoxLayout.Y_AXIS));
        body.add(title);
        body.add(Box.createVerticalStrut(6));
        body.add(message);

        JPanel actions = new JPanel(new FlowLayout(FlowLayout.RIGHT, 8, 0));
        actions.setOpaque(false);

        StyledButton cancelBtn = new StyledButton("İptal", Theme.BG_CARD, Theme.BG_CARD_ALT, Theme.TEXT_PRIMARY, 10, Theme.FONT_BODY_BOLD);
        cancelBtn.addActionListener(e -> dialog.dispose());

        StyledButton confirmBtn = new StyledButton("Evet, Kes", Theme.DANGER, Theme.DANGER_HOVER, Color.WHITE, 10, Theme.FONT_BODY_BOLD);
        confirmBtn.addActionListener(e -> {
            dialog.dispose();
            transport.disconnect();
        });

        actions.add(cancelBtn);
        actions.add(confirmBtn);

        root.add(body, BorderLayout.CENTER);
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
        feedbackLabel.setText(message);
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
                g2.setColor(kind == Kind.CLOSE ? new Color(190, 38, 46, 210) : Theme.RAIL_HOVER_BG);
                g2.fillRoundRect(4, 5, w - 8, h - 10, 8, 8);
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
                    setFeedback("Masaüstü panosu boş.");
                    return;
                }
                handleSendFromDesktop(text);
                setFeedback("Masaüstü panosu gönderildi.");
            }, () -> setFeedback("Masaüstü panosunda metin bulunamadı."));
        } catch (Exception ex) {
            setFeedback("Pano okunamadı: " + ex.getMessage());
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
        if (windowTitleBar != null) {
            windowTitleBar.setPreferredSize(new Dimension(0, Math.round(38 * scale)));
        }
        if (titleLogoSlot != null) {
            titleLogoSlot.setPreferredSize(new Dimension(Math.round(60 * scale), Math.round(38 * scale)));
        }
        if (leftRailPanel != null) {
            int baseW = sidebarExpanded ? 192 : 60;
            leftRailPanel.setPreferredSize(new Dimension(Math.round(baseW * scale), 0));
        }
        if (sidebarToggleBtn != null) {
            sidebarToggleBtn.setUiScale(scale);
        }
        if (titleZoomLabel != null && titleZoomPill != null) {
            titleZoomLabel.setText("%" + clamped);
            titleZoomPill.setVisible(clamped != 100);
        }
        if (footerZoomLabel != null) {
            footerZoomLabel.setText("%" + clamped);
        }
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
            persistUiPreference("Görünüm ölçeği: %" + clamped);
        }
    }

    private void updateResponsiveChrome() {
        int winW = getWidth();
        if (winW <= 0) {
            return;
        }
        float scale = Math.max(0.85f, Theme.getScale());
        if (userPrefersSidebarExpanded) {
            int collapseThreshold = Math.round(770 * scale);
            int expandThreshold = Math.round(810 * scale);
            if (!autoCollapsedSidebar && winW < collapseThreshold) {
                autoCollapsedSidebar = true;
                applySidebarVisualState(false);
            } else if (autoCollapsedSidebar && winW >= expandThreshold) {
                autoCollapsedSidebar = false;
                applySidebarVisualState(true);
            }
        }
        if (paletteHintLabel != null) {
            paletteHintLabel.setText(winW < Math.round(690 * scale) ? "Ctrl+K" : "Ctrl+K Komutlar");
        }
        updateLatencyPillVisibility();
    }

    private void updateLatencyPillVisibility() {
        if (latencyPill == null) {
            return;
        }
        if (!latencyPillWanted) {
            latencyPill.setVisible(false);
            return;
        }
        int workspaceW = contentPanel != null && contentPanel.getWidth() > 0
                ? contentPanel.getWidth()
                : Math.max(300, getWidth() - (leftRailPanel != null ? leftRailPanel.getWidth() : 60));
        boolean fits = workspaceW >= Math.round(445 * Math.max(0.85f, Theme.getScale()));
        latencyPill.setVisible(fits);
    }

    private void toggleSidebarExpanded() {
        setSidebarExpanded(!sidebarExpanded, true);
    }

    private void setSidebarExpanded(boolean expanded, boolean persist) {
        this.userPrefersSidebarExpanded = expanded;
        this.autoCollapsedSidebar = false;
        applySidebarVisualState(expanded);
        if (persist) {
            this.currentSettings = currentSettings.withSidebarExpanded(expanded);
            settingsView.applySettings(currentSettings);
            persistUiPreference(expanded ? "Sol menü genişletildi." : "Sol menü daraltıldı.");
        }
    }

    private void applySidebarVisualState(boolean expanded) {
        this.sidebarExpanded = expanded;
        for (RailIconButton btn : railButtons) {
            btn.setExpanded(expanded);
        }
        if (sidebarToggleBtn != null) {
            sidebarToggleBtn.setExpanded(expanded);
        }
        if (leftRailPanel != null) {
            leftRailPanel.setPreferredSize(new Dimension(Math.round((expanded ? 192 : 60) * Theme.getScale()), 0));
            leftRailPanel.revalidate();
            leftRailPanel.repaint();
        }
        if (rootPanel != null) {
            rootPanel.revalidate();
            rootPanel.repaint();
        }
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
            persistUiPreference(enabled ? "Pencere her zaman üstte sabitlendi." : "Her zaman üstte sabitlemesi kapatıldı.");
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
        popup.show(viewMenuBtn, 0, viewMenuBtn.getHeight() + 4);
    }

    private void showViewMenuAtFooter() {
        if (footerZoomLabel == null) {
            showViewMenu();
            return;
        }
        JPopupMenu popup = buildDarkViewPopup();
        Dimension pref = popup.getPreferredSize();
        popup.show(footerZoomLabel, -Math.max(0, pref.width - footerZoomLabel.getWidth()), -pref.height - 6);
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

        stack.add(new PopupRow("Yakınlaştır  (%" + currentZoomPercent + ")", "Ctrl +", false, false, () -> {
            popup.setVisible(false);
            adjustZoom(UiZoom.STEP_PERCENT);
        }));
        stack.add(new PopupRow("Uzaklaştır", "Ctrl -", false, false, () -> {
            popup.setVisible(false);
            adjustZoom(-UiZoom.STEP_PERCENT);
        }));
        stack.add(new PopupRow("Varsayılan Boyut (%100)", "Ctrl 0", false, false, () -> {
            popup.setVisible(false);
            applyZoomPercent(100, true);
        }));

        stack.add(buildPopupSeparator());

        stack.add(new PopupRow("Geniş Sol Menü", "Ctrl+B", true, sidebarExpanded, () -> {
            popup.setVisible(false);
            toggleSidebarExpanded();
        }));
        stack.add(new PopupRow("Her Zaman Üstte", "Ctrl+T", true, alwaysOnTopPref, () -> {
            popup.setVisible(false);
            toggleAlwaysOnTopPref();
        }));

        stack.add(buildPopupSeparator());

        stack.add(new PopupRow("Komut Paleti...", "Ctrl+K", false, false, () -> {
            popup.setVisible(false);
            openCommandPalette();
        }));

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
        items.add(new ActionItem("Ana Merkez", "Sayfa", "Ctrl+1", () -> switchPage(PAGE_HOME)));
        items.add(new ActionItem("Panolar", "Sayfa", "Ctrl+2", () -> switchPage(PAGE_CLIPBOARD)));
        items.add(new ActionItem("Dosya Aktarımı", "Sayfa", "Ctrl+3", () -> switchPage(PAGE_FILES)));
        items.add(new ActionItem("Bildirimler", "Sayfa", "Ctrl+4", () -> switchPage(PAGE_NOTIFICATIONS)));
        items.add(new ActionItem("Ekran Yansıtma", "Sayfa", "Ctrl+5", () -> switchPage(PAGE_SCREEN)));
        items.add(new ActionItem("Uzak Fare", "Sayfa", "Ctrl+6", () -> switchPage(PAGE_MOUSE)));
        items.add(new ActionItem("Oyun Kolu", "Sayfa", "Ctrl+7", () -> switchPage(PAGE_GAMEPAD)));
        items.add(new ActionItem("Ayarlar", "Sayfa", "Ctrl+8 / Ctrl+,", () -> switchPage(PAGE_SETTINGS)));

        items.add(new ActionItem("Görünümü Yakınlaştır (+%10)", "Görünüm", "Ctrl++", () -> adjustZoom(UiZoom.STEP_PERCENT)));
        items.add(new ActionItem("Görünümü Uzaklaştır (-%10)", "Görünüm", "Ctrl+-", () -> adjustZoom(-UiZoom.STEP_PERCENT)));
        items.add(new ActionItem("Görünüm Varsayılan (%100)", "Görünüm", "Ctrl+0", () -> applyZoomPercent(100, true)));
        items.add(new ActionItem(sidebarExpanded ? "Sol Menüyü Daralt" : "Sol Menüyü Genişlet", "Görünüm", "Ctrl+B", this::toggleSidebarExpanded));
        items.add(new ActionItem(alwaysOnTopPref ? "Her Zaman Üstte: Kapat" : "Her Zaman Üstte: Aç", "Pencere", "Ctrl+T", this::toggleAlwaysOnTopPref));

        items.add(new ActionItem("Masaüstü Panosunu Gönder", "Aksiyon", "", this::sendCurrentDesktopClipboard));
        items.add(new ActionItem("Yeni QR / Eşleştirme Kodu Oluştur", "Bağlantı", "", transport::regeneratePairing));
        if (transport.getState().connected()) {
            items.add(new ActionItem("Aktif Bağlantıyı Kes", "Bağlantı", "", this::confirmAndDisconnect));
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

        String[] pages = {PAGE_HOME, PAGE_CLIPBOARD, PAGE_FILES, PAGE_NOTIFICATIONS, PAGE_SCREEN, PAGE_MOUSE, PAGE_GAMEPAD, PAGE_SETTINGS};
        for (int i = 0; i < pages.length; i++) {
            final String targetPage = pages[i];
            bindKey(im, am, KeyStroke.getKeyStroke(KeyEvent.VK_1 + i, ctrl), "page_" + i, () -> switchPage(targetPage));
            bindKey(im, am, KeyStroke.getKeyStroke(KeyEvent.VK_NUMPAD1 + i, ctrl), "pageNum_" + i, () -> switchPage(targetPage));
        }

        bindKey(im, am, KeyStroke.getKeyStroke(KeyEvent.VK_COMMA, ctrl), "pageSettingsComma", () -> switchPage(PAGE_SETTINGS));
        bindKey(im, am, KeyStroke.getKeyStroke(KeyEvent.VK_B, ctrl), "toggleSidebar", this::toggleSidebarExpanded);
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

    private static final class TitleMenuButton extends JButton {
        private boolean hovered = false;

        TitleMenuButton(String text) {
            super(text);
            setFont(Theme.FONT_SMALL_BOLD);
            setForeground(Theme.TEXT_SECONDARY);
            setFocusPainted(false);
            setBorderPainted(false);
            setContentAreaFilled(false);
            setOpaque(false);
            setMargin(new Insets(3, 10, 3, 22));
            setHorizontalAlignment(javax.swing.SwingConstants.LEFT);
            setCursor(Cursor.getPredefinedCursor(Cursor.HAND_CURSOR));
            addMouseListener(new MouseAdapter() {
                @Override
                public void mouseEntered(MouseEvent e) {
                    hovered = true;
                    setForeground(Theme.TEXT_PRIMARY);
                    repaint();
                }

                @Override
                public void mouseExited(MouseEvent e) {
                    hovered = false;
                    setForeground(Theme.TEXT_SECONDARY);
                    repaint();
                }
            });
        }

        @Override
        protected void paintComponent(Graphics g) {
            Graphics2D g2 = (Graphics2D) g.create();
            g2.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
            if (hovered) {
                g2.setColor(Theme.RAIL_HOVER_BG);
                g2.fillRoundRect(0, 2, getWidth(), getHeight() - 4, 8, 8);
            }
            g2.dispose();
            super.paintComponent(g);

            Graphics2D cg = (Graphics2D) g.create();
            cg.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
            cg.setRenderingHint(RenderingHints.KEY_STROKE_CONTROL, RenderingHints.VALUE_STROKE_PURE);
            cg.setColor(hovered ? Theme.TEXT_PRIMARY : Theme.TEXT_MUTED);
            cg.setStroke(new BasicStroke(1.5f, BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND));
            int cx = getWidth() - Math.max(10, Theme.scaled(11));
            int cy = getHeight() / 2 + 1;
            int s = Math.max(3, Theme.scaled(3));
            cg.drawLine(cx - s, cy - s / 2, cx, cy + s / 2 + 1);
            cg.drawLine(cx, cy + s / 2 + 1, cx + s, cy - s / 2);
            cg.dispose();
        }
    }

    private static final class SidebarToggleButton extends JButton {
        private boolean expanded = false;
        private boolean hovered = false;
        private float uiScale = 1.0f;

        SidebarToggleButton() {
            setFocusPainted(false);
            setBorderPainted(false);
            setContentAreaFilled(false);
            setOpaque(false);
            setCursor(Cursor.getPredefinedCursor(Cursor.HAND_CURSOR));
            updateBounds();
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

        void setExpanded(boolean expanded) {
            this.expanded = expanded;
            setToolTipText(expanded ? "Menüyü daralt (Ctrl+B)" : "Menüyü genişlet (Ctrl+B)");
            updateBounds();
            revalidate();
            repaint();
        }

        void setUiScale(float uiScale) {
            this.uiScale = Math.max(0.85f, Math.min(1.40f, uiScale));
            updateBounds();
            revalidate();
            repaint();
        }

        private void updateBounds() {
            int baseW = expanded ? 172 : 40;
            Dimension d = new Dimension(Math.round(baseW * uiScale), Math.round(32 * uiScale));
            setPreferredSize(d);
            setMinimumSize(d);
            setMaximumSize(d);
        }

        @Override
        protected void paintComponent(Graphics g) {
            Graphics2D g2 = (Graphics2D) g.create();
            g2.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
            g2.setRenderingHint(RenderingHints.KEY_STROKE_CONTROL, RenderingHints.VALUE_STROKE_PURE);
            g2.setRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING, RenderingHints.VALUE_TEXT_ANTIALIAS_ON);

            int w = getWidth();
            int h = getHeight();
            if (hovered) {
                g2.setColor(Theme.RAIL_HOVER_BG);
                g2.fillRoundRect(1, 1, w - 2, h - 2, Math.round(10 * uiScale), Math.round(10 * uiScale));
            }

            g2.setColor(hovered ? Theme.TEXT_PRIMARY : Theme.TEXT_MUTED);
            g2.setStroke(new BasicStroke(1.6f, BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND));

            int cx = expanded ? Math.round(23 * uiScale) : (w / 2);
            int cy = h / 2;
            int s = Math.round(4 * uiScale);
            if (expanded) {
                g2.drawLine(cx + s / 2, cy - s, cx - s / 2, cy);
                g2.drawLine(cx - s / 2, cy, cx + s / 2, cy + s);
                g2.setFont(Theme.FONT_SMALL);
                java.awt.FontMetrics fm = g2.getFontMetrics();
                int textX = Math.round(44 * uiScale);
                int textY = (h - fm.getHeight()) / 2 + fm.getAscent();
                g2.drawString("Menüyü Daralt", textX, textY);
            } else {
                g2.drawLine(cx - s / 2, cy - s, cx + s / 2, cy);
                g2.drawLine(cx + s / 2, cy, cx - s / 2, cy + s);
            }
            g2.dispose();
        }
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
