package agabridge.ui;

import agabridge.model.ConnectionMode;
import agabridge.service.ScreenMirrorService;
import agabridge.service.SyncTransport;
import java.awt.BasicStroke;
import java.awt.BorderLayout;
import java.awt.Color;
import java.awt.Component;
import java.awt.Cursor;
import java.awt.Dimension;
import java.awt.FlowLayout;
import java.awt.Graphics;
import java.awt.Graphics2D;
import java.awt.GridBagLayout;
import java.awt.Insets;
import java.awt.Point;
import java.awt.Rectangle;
import java.awt.RenderingHints;
import java.awt.event.KeyAdapter;
import java.awt.event.KeyEvent;
import java.awt.event.MouseAdapter;
import java.awt.event.MouseEvent;
import java.awt.event.MouseWheelEvent;
import java.awt.event.WindowAdapter;
import java.awt.event.WindowEvent;
import java.awt.geom.RoundRectangle2D;
import java.awt.image.BufferedImage;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.function.Consumer;
import javax.swing.BorderFactory;
import javax.swing.Box;
import javax.swing.BoxLayout;
import javax.swing.JButton;
import javax.swing.JFrame;
import javax.swing.JLabel;
import javax.swing.JPanel;
import javax.swing.JPopupMenu;
import javax.swing.SwingConstants;
import javax.swing.SwingUtilities;
import javax.swing.Timer;
import javax.swing.border.EmptyBorder;

/**
 * Sifreli H.264 telefon ekran yansitma ve uzaktan dokunma/klavye kontrol sekmesi.
 * Ana pencere icinde yerlesik olarak veya bagimsiz boyutlandirilabilir ayri pencerede calisir.
 */
public class ScreenMirrorView extends JPanel {
    private enum QualityPreset {
        P720("720p · 30fps", 720, 1800, 30),
        P960("960p · 30fps", 960, 3000, 30),
        P1080("1080p · 60fps", 1080, 5000, 60);

        final String label;
        final int maxSize;
        final int bitrateKbps;
        final int fps;

        QualityPreset(String label, int maxSize, int bitrateKbps, int fps) {
            this.label = label;
            this.maxSize = maxSize;
            this.bitrateKbps = bitrateKbps;
            this.fps = fps;
        }
    }

    private final ScreenMirrorService mirrorService;
    private final SyncTransport transport;
    private final Consumer<String> feedbackConsumer;

    private final JPanel dockHostPanel;
    private final JPanel mirrorStagePanel;
    private final JPanel poppedOutPlaceholder;

    private StyledButton startStopBtn;
    private StyledButton popOutBtn;
    private final List<StyledButton> presetButtons = new ArrayList<>();
    private RoundedPanel streamBadge;
    private JLabel streamBadgeLabel;
    private RoundedPanel touchBadge;
    private JLabel touchBadgeLabel;
    private ScreenCanvasPanel screenCanvas;

    private JFrame popoutFrame;
    private JPanel popoutDockBar;
    private PopoutIconButton popoutStartStopBtn;
    private PopoutIconButton popoutPinBtn;
    private PopoutIconButton popoutQualityBtn;
    private boolean poppedOut = false;
    private boolean alwaysOnTop = false;

    private QualityPreset selectedPreset = QualityPreset.P960;
    private volatile boolean connected = false;
    private volatile ConnectionMode connectionMode = ConnectionMode.QR_WIFI;
    private volatile boolean pendingApproval = false;
    private volatile boolean streaming = false;
    private volatile boolean touchControlEnabled = false;
    private volatile int streamWidth = 0;
    private volatile int streamHeight = 0;
    private volatile int currentFps = 0;
    private volatile long lastReportedFpsUpdateMs = 0L;
    private volatile Boolean cachedFfmpegAvailable = null;

    public ScreenMirrorView(
            ScreenMirrorService mirrorService,
            SyncTransport transport,
            Consumer<String> feedbackConsumer
    ) {
        this.mirrorService = mirrorService;
        this.transport = transport;
        this.feedbackConsumer = feedbackConsumer;

        setOpaque(false);
        setLayout(new BorderLayout());
        setBorder(new EmptyBorder(4, 22, 20, 22));

        this.dockHostPanel = new JPanel(new BorderLayout());
        this.dockHostPanel.setOpaque(false);

        this.mirrorStagePanel = buildStagePanel();
        this.poppedOutPlaceholder = buildPoppedOutPlaceholder();

        this.dockHostPanel.add(mirrorStagePanel, BorderLayout.CENTER);
        add(dockHostPanel, BorderLayout.CENTER);

        wireMirrorService();
        refreshUiState();
        probeFfmpegAsync();
    }

    private void probeFfmpegAsync() {
        Thread t = new Thread(() -> {
            cachedFfmpegAvailable = mirrorService.isFfmpegAvailable();
            SwingUtilities.invokeLater(() -> {
                if (screenCanvas != null) {
                    screenCanvas.repaint();
                }
            });
        }, "agabridge-ffmpeg-probe");
        t.setDaemon(true);
        t.start();
    }

    private JPanel buildStagePanel() {
        JPanel stage = Karo.panel(new BorderLayout(14, 0));
        ScrollablePanel controls = new ScrollablePanel(new BorderLayout());
        JPanel group = Karo.stack(Karo.hero(Lang.text("Ekran", "Screen"), Lang.text("Telefonu yansıt", "Mirror your phone"), "screen"),
                buildTopToolbar(), buildBottomNavBar());
        controls.add(group, BorderLayout.NORTH);
        javax.swing.JScrollPane scroll = Karo.scroll(controls);
        stage.add(scroll, BorderLayout.WEST);
        stage.addComponentListener(new java.awt.event.ComponentAdapter() {
            @Override public void componentResized(java.awt.event.ComponentEvent e) {
                int width = Math.max(282, Math.min(Theme.scaled(324), stage.getWidth() * 46 / 100));
                if (scroll.getWidth() != width) {
                    scroll.setPreferredSize(new Dimension(width, 0));
                    stage.revalidate();
                }
            }
        });
        scroll.setPreferredSize(new Dimension(324, 0));
        screenCanvas = new ScreenCanvasPanel();
        stage.add(screenCanvas, BorderLayout.CENTER);
        return stage;
    }

    private JPanel buildTopToolbar() {
        JPanel card = Karo.card(new BorderLayout(0, 10));
        card.setBorder(new EmptyBorder(14, 16, 14, 16));
        JPanel presets = Karo.panel(new java.awt.GridLayout(0, 1, 0, 6));
        startStopBtn = new StyledButton(
                Lang.text("Yansıtmayı başlat", "Start mirroring"),
                Theme.ACCENT,
                Theme.ACCENT_HOVER,
                Theme.PILL_ACTIVE_FG,
                10,
                Theme.FONT_SMALL_BOLD
        );
        startStopBtn.setMinHeight(30);
        startStopBtn.setMargin(new Insets(5, 13, 5, 13));
        startStopBtn.addActionListener(e -> handleStartStopClicked());
        card.add(Karo.label(Lang.text("Görüntü kalitesi", "Video quality"), Theme.FONT_SECTION, Theme.TEXT_PRIMARY), BorderLayout.NORTH);

        for (QualityPreset preset : QualityPreset.values()) {
            StyledButton presetBtn = new StyledButton(
                    preset.label,
                    Theme.BG_INPUT,
                    Theme.BG_CARD_ALT,
                    Theme.TEXT_SECONDARY,
                    10,
                    Theme.FONT_SMALL,
                    Theme.BORDER_SUBTLE
            );
            presetBtn.setMinHeight(28);
            presetBtn.setMargin(new Insets(4, 9, 4, 9));
            presetBtn.addActionListener(e -> selectPreset(preset));
            presetButtons.add(presetBtn);
            presets.add(presetBtn);
        }

        streamBadge = new RoundedPanel(10, Theme.BG_INPUT, Theme.BORDER_SUBTLE, new FlowLayout(FlowLayout.CENTER, 8, 4));
        streamBadgeLabel = new JLabel(Lang.text("Hazır · AES-256 H.264", "Ready · AES-256 H.264"));
        streamBadgeLabel.setFont(Theme.FONT_SMALL);
        streamBadgeLabel.setForeground(Theme.TEXT_SECONDARY);
        streamBadge.add(streamBadgeLabel);

        touchBadge = new RoundedPanel(10, Theme.WARNING_BG, Theme.WARNING, new FlowLayout(FlowLayout.CENTER, 8, 4));
        touchBadgeLabel = new JLabel(Lang.text("Yalnızca izleme", "View only"));
        touchBadgeLabel.setFont(Theme.FONT_SMALL);
        touchBadgeLabel.setForeground(Theme.WARNING);
        touchBadge.add(touchBadgeLabel);

        popOutBtn = new StyledButton(
                Lang.text("Ayrı pencerede aç", "Open in separate window"),
                Theme.BG_INPUT,
                Theme.BG_CARD_ALT,
                Theme.TEXT_PRIMARY,
                10,
                Theme.FONT_SMALL_BOLD,
                Theme.BORDER_SUBTLE
        );
        popOutBtn.setMinHeight(28);
        popOutBtn.setMargin(new Insets(4, 11, 4, 11));
        popOutBtn.addActionListener(e -> togglePopOut());

        card.add(presets, BorderLayout.CENTER);
        JPanel status = Karo.panel(new java.awt.GridLayout(0, 1, 0, 5));
        status.add(streamBadge);
        status.add(touchBadge);
        status.add(startStopBtn);
        status.add(popOutBtn);
        card.add(status, BorderLayout.SOUTH);
        return card;
    }

    private JPanel buildBottomNavBar() {
        JPanel card = Karo.card(new BorderLayout(0, 8));
        card.setBorder(new EmptyBorder(14, 16, 14, 16));
        card.add(Karo.label(Lang.text("Telefon tuşları", "Phone buttons"), Theme.FONT_SECTION, Theme.TEXT_PRIMARY), BorderLayout.NORTH);
        JPanel nav = Karo.panel(new java.awt.GridLayout(0, 2, 6, 6));
        nav.add(createNavButton(Lang.text("Geri", "Back"), "ACTION|BACK"));
        nav.add(createNavButton(Lang.text("Ana ekran", "Home"), "ACTION|HOME"));
        nav.add(createNavButton(Lang.text("Son açılanlar", "Recents"), "ACTION|RECENTS"));
        nav.add(createNavButton(Lang.text("Bildirimler", "Notifications"), "ACTION|NOTIFICATIONS"));
        nav.add(createNavButton(Lang.text("Kilit", "Lock"), "ACTION|LOCK"));
        card.add(nav);
        return card;
    }

    private StyledButton createNavButton(String label, String actionPayload) {
        StyledButton btn = new StyledButton(
                label,
                Theme.BG_INPUT,
                Theme.BG_CARD_ALT,
                Theme.TEXT_PRIMARY,
                10,
                Theme.FONT_SMALL,
                Theme.BORDER_SUBTLE
        );
        btn.setMinHeight(28);
        btn.setMargin(new Insets(4, 4, 4, 4));
        btn.addActionListener(e -> sendTouchOrWarn(actionPayload));
        return btn;
    }

    private JPanel buildPoppedOutPlaceholder() {
        JPanel wrap = new JPanel(new GridBagLayout());
        wrap.setOpaque(false);

        RoundedPanel card = new RoundedPanel(20, Theme.BG_CARD, Theme.BORDER);
        card.setLayout(new BoxLayout(card, BoxLayout.Y_AXIS));
        card.setBorder(new EmptyBorder(26, 30, 26, 30));

        JLabel title = new JLabel(Lang.text("Ekran yansıtma ayrı pencerede açık", "Mirroring in a separate window"));
        title.setFont(Theme.FONT_SECTION);
        title.setForeground(Theme.TEXT_PRIMARY);
        title.setAlignmentX(Component.CENTER_ALIGNMENT);

        JLabel sub = new JLabel(Lang.text("<html><div style='text-align:center;'>Yayın kesilmeden pencereyi taşıyabilir, yeniden boyutlandırabilir veya geri alabilirsiniz.</div></html>", "<html><div style='text-align:center;'>Move, resize or restore the window without interrupting the stream.</div></html>"));
        sub.setFont(Theme.FONT_SMALL);
        sub.setForeground(Theme.TEXT_SECONDARY);
        sub.setHorizontalAlignment(SwingConstants.CENTER);
        sub.setAlignmentX(Component.CENTER_ALIGNMENT);
        sub.setMinimumSize(new Dimension(0, 0));

        JPanel actions = new JPanel(new WrapLayout(FlowLayout.CENTER, 10, 6));
        actions.setOpaque(false);

        StyledButton bringFrontBtn = new StyledButton(
                Lang.text("Öne getir", "Bring to front"),
                Theme.BG_INPUT,
                Theme.BG_CARD_ALT,
                Theme.TEXT_PRIMARY,
                10,
                Theme.FONT_BODY_BOLD,
                Theme.BORDER
        );
        bringFrontBtn.addActionListener(e -> {
            if (popoutFrame != null) {
                popoutFrame.setExtendedState(popoutFrame.getExtendedState() & ~JFrame.ICONIFIED);
                popoutFrame.toFront();
                popoutFrame.requestFocus();
            }
        });

        StyledButton dockBackBtn = new StyledButton(
                Lang.text("Ana pencereye al", "Return to main window"),
                Theme.ACCENT,
                Theme.ACCENT_HOVER,
                Theme.PILL_ACTIVE_FG,
                10,
                Theme.FONT_BODY_BOLD
        );
        dockBackBtn.addActionListener(e -> dockBack());

        actions.add(bringFrontBtn);
        actions.add(dockBackBtn);

        javax.swing.JComponent monitor = Karo.art("screen", 150, 112);
        monitor.setAlignmentX(java.awt.Component.CENTER_ALIGNMENT);
        card.add(monitor);
        card.add(Box.createVerticalStrut(12));
        card.add(title);
        card.add(Box.createVerticalStrut(8));
        card.add(sub);
        card.add(Box.createVerticalStrut(18));
        card.add(actions);

        wrap.add(card);
        return wrap;
    }

    private void wireMirrorService() {
        mirrorService.addListener(new ScreenMirrorService.Listener() {
            @Override
            public void onStreamStarted(int width, int height, int fps) {
                SwingUtilities.invokeLater(() -> {
                    pendingApproval = false;
                    streaming = true;
                    streamWidth = width;
                    streamHeight = height;
                    currentFps = fps;
                    lastReportedFpsUpdateMs = System.currentTimeMillis();
                    refreshUiState();
                    emitFeedback(String.format(Locale.US, Lang.text("Ekran yansıtma başladı (%dx%d · %d fps).", "Mirroring started (%dx%d · %d fps)."), width, height, fps));
                });
            }

            @Override
            public void onFrameReady(BufferedImage frame, int width, int height, int fps) {
                streamWidth = width;
                streamHeight = height;
                currentFps = fps;
                screenCanvas.updateFrame(frame, width, height);
                long now = System.currentTimeMillis();
                if (now - lastReportedFpsUpdateMs >= 850L) {
                    lastReportedFpsUpdateMs = now;
                    SwingUtilities.invokeLater(() -> {
                        if (streaming && streamWidth > 0 && streamHeight > 0) {
                            streamBadgeLabel.setText(String.format(Locale.US, "%dx%d · %d fps · AES-256",
                                    streamWidth, streamHeight, currentFps));
                            updatePopoutTitle();
                        }
                    });
                }
            }

            @Override
            public void onStreamStopped(String reason) {
                SwingUtilities.invokeLater(() -> {
                    pendingApproval = false;
                    streaming = false;
                    streamWidth = 0;
                    streamHeight = 0;
                    currentFps = 0;
                    screenCanvas.clearFrame();
                    refreshUiState();
                    if (reason != null && !reason.isBlank()) {
                        emitFeedback(reason);
                    }
                });
            }

            @Override
            public void onStreamError(String message) {
                SwingUtilities.invokeLater(() -> {
                    pendingApproval = false;
                    refreshUiState();
                    if (message != null && !message.isBlank()) {
                        emitFeedback(message);
                    }
                });
            }
        });
    }

    public void onConnected(ConnectionMode mode) {
        this.connected = true;
        this.connectionMode = (mode != null) ? mode : ConnectionMode.QR_WIFI;
        refreshUiState();
    }

    public void onDisconnected() {
        this.connected = false;
        this.pendingApproval = false;
        this.streaming = false;
        this.touchControlEnabled = false;
        this.streamWidth = 0;
        this.streamHeight = 0;
        this.currentFps = 0;
        mirrorService.stopStream();
        screenCanvas.clearFrame();
        refreshUiState();
    }

    public void handleRemoteControlMessage(String payload) {
        if (payload == null || payload.isBlank()) {
            return;
        }
        String[] parts = payload.split("\\|");
        if (parts.length < 2 || !"STATE".equalsIgnoreCase(parts[0])) {
            return;
        }
        String state = parts[1].toUpperCase(Locale.ROOT);
        switch (state) {
            case "PENDING" -> {
                pendingApproval = true;
                refreshUiState();
                emitFeedback(Lang.text("Telefondaki ekran paylaşımı onayını kabul edin.", "Approve screen sharing on your phone."));
            }
            case "ACTIVE" -> {
                pendingApproval = false;
                if (parts.length >= 4) {
                    try {
                        streamWidth = Integer.parseInt(parts[2]);
                        streamHeight = Integer.parseInt(parts[3]);
                    } catch (NumberFormatException ignored) {
                    }
                }
                if (parts.length >= 5) {
                    touchControlEnabled = "1".equals(parts[4]);
                }
                refreshUiState();
            }
            case "TOUCH" -> {
                if (parts.length >= 3) {
                    touchControlEnabled = "1".equals(parts[2]);
                    refreshUiState();
                    emitFeedback(touchControlEnabled
                            ? Lang.text("Telefonda dokunma kontrolü açıldı.", "Phone touch control enabled.")
                            : Lang.text("Telefonda dokunma kontrolü kapatıldı (sadece izleme).", "Touch disabled (view only)."));
                }
            }
            case "STOPPED" -> {
                pendingApproval = false;
                streaming = false;
                mirrorService.stopStream();
                screenCanvas.clearFrame();
                refreshUiState();
                if (parts.length >= 3 && !parts[2].isBlank()) {
                    emitFeedback(remoteMessage(parts[2]));
                }
            }
            case "ERROR" -> {
                pendingApproval = false;
                streaming = false;
                mirrorService.stopStream();
                screenCanvas.clearFrame();
                refreshUiState();
                if (parts.length >= 3 && !parts[2].isBlank()) {
                    emitFeedback(remoteMessage(parts[2]));
                }
            }
            default -> {
            }
        }
    }

    public void shutdown() {
        dockBack();
        mirrorService.shutdown();
    }

    private void selectPreset(QualityPreset preset) {
        this.selectedPreset = preset;
        refreshUiState();
        if (streaming || pendingApproval) {
            emitFeedback(Lang.text("Yeni kalite bir sonraki yansıtma başlatıldığında uygulanacak (", "Quality applies next time you start mirroring (") + preset.label + ").");
        }
    }

    private void handleStartStopClicked() {
        if (streaming || pendingApproval) {
            pendingApproval = false;
            transport.sendScreenControl("STOP");
            mirrorService.stopStream();
            streaming = false;
            screenCanvas.clearFrame();
            refreshUiState();
            emitFeedback(Lang.text("Ekran yansıtma durduruldu.", "Mirroring stopped."));
            return;
        }
        if (!connected) {
            emitFeedback(Lang.text("Ekran yansıtma için önce telefonu bağlayın.", "Connect your phone before mirroring."));
            return;
        }
        if (connectionMode == ConnectionMode.BLUETOOTH) {
            emitFeedback(Lang.text("Ekran yansıtma yalnızca Wi-Fi bağlantısında kullanılabilir.", "Mirroring requires Wi-Fi."));
            return;
        }
        boolean hasFfmpeg = cachedFfmpegAvailable != null ? cachedFfmpegAvailable : mirrorService.isFfmpegAvailable();
        cachedFfmpegAvailable = hasFfmpeg;
        if (!hasFfmpeg) {
            boolean win = System.getProperty("os.name", "").toLowerCase(Locale.ROOT).contains("win");
            emitFeedback(win
                    ? Lang.text("Sistemde ffmpeg bulunamadı. Kurulum: winget install Gyan.FFmpeg", "ffmpeg missing. Install with winget install Gyan.FFmpeg")
                    : Lang.text("Sistemde ffmpeg bulunamadı.", "ffmpeg not found."));
            refreshUiState();
            return;
        }

        String cmd = "START|" + selectedPreset.maxSize + "|" + selectedPreset.bitrateKbps + "|" + selectedPreset.fps;
        if (transport.sendScreenControl(cmd)) {
            pendingApproval = true;
            refreshUiState();
            emitFeedback(Lang.text("Telefondan ekran paylaşımı onayı bekleniyor...", "Waiting for screen sharing approval..."));
        } else {
            emitFeedback(Lang.text("Yansıtma isteği telefona gönderilemedi.", "Could not send mirroring request."));
        }
    }

    private void sendTouchOrWarn(String payload) {
        if (!connected) {
            emitFeedback(Lang.text("Önce telefon bağlantısı kurun.", "Connect your phone first."));
            return;
        }
        if (!touchControlEnabled) {
            emitFeedback(Lang.text("Dokunma kontrolü için telefondaki Ekran Yansıtma sayfasından Erişilebilirlik iznini açın.", "Enable accessibility on the Screen mirroring page on your phone."));
            return;
        }
        transport.sendScreenTouch(payload);
    }

    private void togglePopOut() {
        if (poppedOut) {
            dockBack();
        } else {
            popOut();
        }
    }

    private void popOut() {
        if (poppedOut) {
            return;
        }
        poppedOut = true;
        mirrorStagePanel.remove(screenCanvas);
        dockHostPanel.removeAll();
        dockHostPanel.add(poppedOutPlaceholder, BorderLayout.CENTER);
        dockHostPanel.revalidate();
        dockHostPanel.repaint();

        popoutFrame = new JFrame(Lang.text("AgaBridge — Telefon Ekranı", "AgaBridge — Phone screen"));
        popoutFrame.setDefaultCloseOperation(JFrame.DO_NOTHING_ON_CLOSE);
        popoutFrame.setIconImages(AppLogo.createWindowIcons());
        popoutFrame.getContentPane().setBackground(Theme.BG_SHELL);
        popoutFrame.setAlwaysOnTop(alwaysOnTop);

        popoutDockBar = buildPopoutDockBar();

        JPanel frameRoot = new JPanel(new BorderLayout(0, 7));
        frameRoot.setBackground(Theme.BG_SHELL);
        frameRoot.setBorder(new EmptyBorder(7, 7, 7, 7));
        frameRoot.add(screenCanvas, BorderLayout.CENTER);
        frameRoot.add(popoutDockBar, BorderLayout.SOUTH);
        popoutFrame.setContentPane(frameRoot);

        int targetH = 780;
        int targetW = 390;
        if (streamWidth > 0 && streamHeight > 0) {
            double aspect = streamWidth / (double) streamHeight;
            int contentH = targetH - 46;
            targetW = Math.max(310, Math.min(920, (int) Math.round(contentH * aspect) + 14));
        }
        popoutFrame.setMinimumSize(new Dimension(296, 420));
        popoutFrame.setSize(targetW, targetH);
        popoutFrame.setLocationRelativeTo(this);
        popoutFrame.addWindowListener(new WindowAdapter() {
            @Override
            public void windowOpened(WindowEvent e) {
                WindowsWindowHelper.applyDarkPopupChrome(popoutFrame);
            }

            @Override
            public void windowClosing(WindowEvent e) {
                dockBack();
            }
        });

        refreshUiState();
        popoutFrame.setVisible(true);
        screenCanvas.requestFocusInWindow();
    }

    void refreshLanguage() {
        if (popoutFrame != null) {
            Lang.refresh(popoutFrame);
            updatePopoutTitle();
            popoutFrame.repaint();
        }
        refreshUiState();
    }

    void refreshIcons(java.util.List<java.awt.Image> icons) {
        if (popoutFrame != null) popoutFrame.setIconImages(icons);
    }

    public void dockBack() {
        if (!poppedOut) {
            return;
        }
        poppedOut = false;
        JFrame frame = popoutFrame;
        popoutFrame = null;
        popoutDockBar = null;
        popoutStartStopBtn = null;
        popoutPinBtn = null;
        popoutQualityBtn = null;
        if (frame != null) {
            frame.getContentPane().removeAll();
            frame.dispose();
        }
        mirrorStagePanel.add(screenCanvas, BorderLayout.CENTER);
        dockHostPanel.removeAll();
        dockHostPanel.add(mirrorStagePanel, BorderLayout.CENTER);
        refreshUiState();
        mirrorStagePanel.revalidate();
        dockHostPanel.revalidate();
        dockHostPanel.repaint();
    }

    private JPanel buildPopoutDockBar() {
        JPanel dock = new RoundedPanel(19, Theme.BG_CARD, null, new WrapLayout(FlowLayout.CENTER, 4, 4));
        dock.setBorder(new EmptyBorder(3, 6, 3, 6));

        PopoutIconButton backBtn = new PopoutIconButton(PopoutIconButton.IconKind.BACK, Lang.text("Geri (Sağ tık)", "Back (right click)"));
        backBtn.addActionListener(e -> sendTouchOrWarn("ACTION|BACK"));

        PopoutIconButton homeBtn = new PopoutIconButton(PopoutIconButton.IconKind.HOME, Lang.text("Ana Ekran (Orta tık)", "Home (middle click)"));
        homeBtn.addActionListener(e -> sendTouchOrWarn("ACTION|HOME"));

        PopoutIconButton recentsBtn = new PopoutIconButton(PopoutIconButton.IconKind.RECENTS, Lang.text("Son Uygulamalar", "Recent apps"));
        recentsBtn.addActionListener(e -> sendTouchOrWarn("ACTION|RECENTS"));

        PopoutIconButton notifsBtn = new PopoutIconButton(PopoutIconButton.IconKind.NOTIFICATIONS, Lang.text("Bildirim Paneli", "Notifications"));
        notifsBtn.addActionListener(e -> sendTouchOrWarn("ACTION|NOTIFICATIONS"));

        PopoutIconButton lockBtn = new PopoutIconButton(PopoutIconButton.IconKind.LOCK, Lang.text("Ekranı Kilitle", "Lock screen"));
        lockBtn.addActionListener(e -> sendTouchOrWarn("ACTION|LOCK"));

        JPanel divider = new JPanel();
        divider.setBackground(Theme.BORDER);
        divider.setPreferredSize(new Dimension(1, 18));

        popoutStartStopBtn = new PopoutIconButton(PopoutIconButton.IconKind.PLAY, Lang.text("Yansıtmayı başlat", "Start mirroring"));
        popoutStartStopBtn.addActionListener(e -> handleStartStopClicked());

        popoutPinBtn = new PopoutIconButton(PopoutIconButton.IconKind.PIN, Lang.text("Her Zaman Üstte", "Always on top"));
        popoutPinBtn.addActionListener(e -> toggleAlwaysOnTop());

        popoutQualityBtn = new PopoutIconButton(PopoutIconButton.IconKind.QUALITY, Lang.text("Kalite ve Durum", "Quality and status"));
        popoutQualityBtn.addActionListener(e -> showPopoutQualityMenu());

        PopoutIconButton dockBackBtn = new PopoutIconButton(PopoutIconButton.IconKind.DOCK_BACK, Lang.text("Ana pencereye al", "Return to main window"));
        dockBackBtn.addActionListener(e -> dockBack());

        dock.add(backBtn);
        dock.add(homeBtn);
        dock.add(recentsBtn);
        dock.add(notifsBtn);
        dock.add(lockBtn);
        dock.add(Box.createHorizontalStrut(3));
        dock.add(divider);
        dock.add(Box.createHorizontalStrut(3));
        dock.add(popoutStartStopBtn);
        dock.add(popoutPinBtn);
        dock.add(popoutQualityBtn);
        dock.add(dockBackBtn);
        return dock;
    }

    private void showPopoutQualityMenu() {
        if (popoutQualityBtn == null) {
            return;
        }
        JPopupMenu popup = new JPopupMenu();
        popup.setBackground(Theme.BG_CARD);
        popup.setBorder(BorderFactory.createCompoundBorder(
                BorderFactory.createLineBorder(Theme.BORDER, 1),
                new EmptyBorder(6, 6, 6, 6)
        ));

        JPanel stack = new JPanel();
        stack.setBackground(Theme.BG_CARD);
        stack.setLayout(new BoxLayout(stack, BoxLayout.Y_AXIS));

        String streamStatus = (streaming && streamWidth > 0 && streamHeight > 0)
                ? String.format(Locale.US, "%dx%d · %d fps · AES-256", streamWidth, streamHeight, Math.max(1, currentFps))
                : (pendingApproval ? Lang.text("Telefondan onay bekleniyor", "Waiting for phone approval") : Lang.text("Hazır · AES-256 H.264", "Ready · AES-256 H.264"));
        String touchStatus = touchControlEnabled ? Lang.text("Dokunma kontrolü açık", "Touch control enabled") : Lang.text("Sadece izleme", "View only");

        JLabel statusHdr = new JLabel(streamStatus);
        statusHdr.setFont(Theme.FONT_SMALL_BOLD);
        statusHdr.setForeground(streaming ? Theme.SUCCESS : Theme.TEXT_PRIMARY);
        statusHdr.setBorder(new EmptyBorder(3, 8, 1, 8));
        statusHdr.setAlignmentX(Component.LEFT_ALIGNMENT);

        JLabel touchHdr = new JLabel(touchStatus);
        touchHdr.setFont(Theme.FONT_SMALL);
        touchHdr.setForeground(touchControlEnabled ? Theme.SUCCESS : Theme.WARNING);
        touchHdr.setBorder(new EmptyBorder(0, 8, 5, 8));
        touchHdr.setAlignmentX(Component.LEFT_ALIGNMENT);

        stack.add(Karo.hero(Lang.text("Kalite", "Quality"), "", "screen"));
        stack.add(statusHdr);
        stack.add(touchHdr);
        stack.add(buildMenuDivider());

        for (QualityPreset preset : QualityPreset.values()) {
            boolean active = preset == selectedPreset;
            stack.add(buildPopupMenuRow((active ? "●  " : "    ") + preset.label, active, () -> {
                popup.setVisible(false);
                selectPreset(preset);
            }));
        }

        popup.add(stack);
        Dimension pref = popup.getPreferredSize();
        popup.show(popoutQualityBtn, Math.min(0, popoutQualityBtn.getWidth() - pref.width), -pref.height - 6);
    }

    private JPanel buildMenuDivider() {
        JPanel wrap = new JPanel(new BorderLayout());
        wrap.setOpaque(false);
        wrap.setBorder(new EmptyBorder(3, 6, 4, 6));
        wrap.setAlignmentX(Component.LEFT_ALIGNMENT);
        JPanel line = new JPanel();
        line.setBackground(Theme.BORDER_SUBTLE);
        line.setPreferredSize(new Dimension(0, 1));
        wrap.add(line, BorderLayout.CENTER);
        return wrap;
    }

    private JPanel buildPopupMenuRow(String text, boolean accent, Runnable onClick) {
        JPanel row = new JPanel(new BorderLayout());
        row.setOpaque(false);
        row.setBorder(new EmptyBorder(6, 10, 6, 14));
        row.setCursor(Cursor.getPredefinedCursor(Cursor.HAND_CURSOR));
        row.setAlignmentX(Component.LEFT_ALIGNMENT);

        JLabel lbl = new JLabel(text);
        lbl.setFont(accent ? Theme.FONT_SMALL_BOLD : Theme.FONT_SMALL);
        lbl.setForeground(accent ? Theme.ACCENT : Theme.TEXT_PRIMARY);
        row.add(lbl, BorderLayout.CENTER);

        row.addMouseListener(new MouseAdapter() {
            @Override
            public void mouseClicked(MouseEvent e) {
                onClick.run();
            }

            @Override
            public void mouseEntered(MouseEvent e) {
                row.setOpaque(true);
                row.setBackground(Theme.BG_CARD_ALT);
                row.repaint();
            }

            @Override
            public void mouseExited(MouseEvent e) {
                row.setOpaque(false);
                row.repaint();
            }
        });
        return row;
    }

    private void updatePopoutTitle() {
        if (popoutFrame == null) {
            return;
        }
        if (streaming && streamWidth > 0 && streamHeight > 0) {
            popoutFrame.setTitle(String.format(Locale.US, "AgaBridge · %dx%d · %d fps",
                    streamWidth, streamHeight, Math.max(1, currentFps)));
        } else if (pendingApproval) {
            popoutFrame.setTitle(Lang.text("AgaBridge · Onay Bekleniyor", "AgaBridge · Waiting for approval"));
        } else {
            popoutFrame.setTitle(Lang.text("AgaBridge — Telefon Ekranı", "AgaBridge — Phone screen"));
        }
    }

    private void toggleAlwaysOnTop() {
        alwaysOnTop = !alwaysOnTop;
        if (popoutFrame != null) {
            popoutFrame.setAlwaysOnTop(alwaysOnTop);
        }
        refreshUiState();
    }

    private void refreshUiState() {
        if (streaming) {
            startStopBtn.setText(Lang.text("Durdur", "Stop"));
            startStopBtn.setColors(Theme.DANGER_HOVER, Theme.DANGER_HOVER.darker(), Theme.TEXT_PRIMARY);
            startStopBtn.setEnabled(true);
        } else if (pendingApproval) {
            startStopBtn.setText(Lang.text("İsteği iptal et", "Cancel request"));
            startStopBtn.setColors(Theme.BG_INPUT, Theme.BG_CARD_ALT, Theme.WARNING);
            startStopBtn.setEnabled(true);
        } else {
            startStopBtn.setText(Lang.text("Yansıtmayı başlat", "Start mirroring"));
            startStopBtn.setColors(Theme.ACCENT, Theme.ACCENT_HOVER, Theme.PILL_ACTIVE_FG);
            startStopBtn.setEnabled(connected && connectionMode != ConnectionMode.BLUETOOTH);
        }

        QualityPreset[] presets = QualityPreset.values();
        for (int i = 0; i < presetButtons.size() && i < presets.length; i++) {
            boolean chosen = presets[i] == selectedPreset;
            presetButtons.get(i).setColors(
                    chosen ? Theme.ACCENT : Theme.BG_INPUT,
                    chosen ? Theme.ACCENT_HOVER : Theme.BG_CARD_ALT,
                    chosen ? Theme.PILL_ACTIVE_FG : Theme.TEXT_SECONDARY
            );
        }

        if (streaming && streamWidth > 0 && streamHeight > 0) {
            streamBadge.setBackground(Theme.SUCCESS_BG);
            streamBadge.setBorderColor(Theme.SUCCESS);
            streamBadgeLabel.setForeground(Theme.SUCCESS);
            streamBadgeLabel.setText(String.format(Locale.US, "%dx%d · %d fps · AES-256",
                    streamWidth, streamHeight, Math.max(1, currentFps)));
        } else if (pendingApproval) {
            streamBadge.setBackground(Theme.WARNING_BG);
            streamBadge.setBorderColor(Theme.WARNING);
            streamBadgeLabel.setForeground(Theme.WARNING);
            streamBadgeLabel.setText(Lang.text("Onay bekleniyor", "Waiting for approval"));
        } else {
            streamBadge.setBackground(Theme.BG_INPUT);
            streamBadge.setBorderColor(Theme.BORDER_SUBTLE);
            streamBadgeLabel.setForeground(Theme.TEXT_SECONDARY);
            streamBadgeLabel.setText(Lang.text("Hazır · AES-256 H.264", "Ready · AES-256 H.264"));
        }

        if (touchControlEnabled) {
            touchBadge.setBackground(Theme.SUCCESS_BG);
            touchBadge.setBorderColor(Theme.SUCCESS);
            touchBadgeLabel.setForeground(Theme.SUCCESS);
            touchBadgeLabel.setText(Lang.text("Dokunma Açık", "Touch enabled"));
        } else {
            touchBadge.setBackground(Theme.WARNING_BG);
            touchBadge.setBorderColor(Theme.WARNING);
            touchBadgeLabel.setForeground(Theme.WARNING);
            touchBadgeLabel.setText(Lang.text("Yalnızca izleme", "View only"));
        }

        popOutBtn.setText(poppedOut ? Lang.text("Ana pencereye al", "Return to main window") : Lang.text("Ayrı pencerede aç", "Open in separate window"));

        if (popoutStartStopBtn != null) {
            if (streaming) {
                popoutStartStopBtn.setIconKind(PopoutIconButton.IconKind.STOP);
                popoutStartStopBtn.setAccentState(Theme.DANGER, true);
                popoutStartStopBtn.setToolTipText(Lang.text("Yansıtmayı Durdur", "Stop mirroring"));
                popoutStartStopBtn.setEnabled(true);
            } else if (pendingApproval) {
                popoutStartStopBtn.setIconKind(PopoutIconButton.IconKind.STOP);
                popoutStartStopBtn.setAccentState(Theme.WARNING, true);
                popoutStartStopBtn.setToolTipText(Lang.text("Onayı İptal Et", "Cancel request"));
                popoutStartStopBtn.setEnabled(true);
            } else {
                popoutStartStopBtn.setIconKind(PopoutIconButton.IconKind.PLAY);
                popoutStartStopBtn.setAccentState(Theme.ACCENT, true);
                popoutStartStopBtn.setToolTipText(Lang.text("Yansıtmayı başlat", "Start mirroring"));
                popoutStartStopBtn.setEnabled(connected && connectionMode != ConnectionMode.BLUETOOTH);
            }
        }
        if (popoutPinBtn != null) {
            popoutPinBtn.setAccentState(alwaysOnTop ? Theme.ACCENT : null, alwaysOnTop);
            popoutPinBtn.setToolTipText(alwaysOnTop ? Lang.text("Üstte Sabit (Kapat)", "Always on top (disable)") : Lang.text("Her Zaman Üstte Tut", "Always on top"));
        }
        updatePopoutTitle();

        screenCanvas.repaint();
    }

    private static String remoteMessage(String message) {
        // Screen sharing messages from older clients use Turkish on the wire.
        return switch (message) {
            case "Ekran paylaşımı izni verilmedi." -> Lang.text(message, "Screen sharing permission denied.");
            case "Ekran yansıtma yalnızca Wi-Fi bağlantısında çalışır." -> Lang.text(message, "Mirroring requires Wi-Fi.");
            case "Güvenli video kanalı hazırlanamadı." -> Lang.text(message, "Cannot open a secure video channel.");
            case "Ekran paylaşımı isteği iptal edildi." -> Lang.text(message, "Screen sharing request canceled.");
            case "Ekran yansıtma durduruldu." -> Lang.text(message, "Screen mirroring stopped.");
            default -> message;
        };
    }

    private void emitFeedback(String msg) {
        if (feedbackConsumer != null && msg != null && !msg.isBlank()) {
            feedbackConsumer.accept(msg);
        }
    }

    private final class ScreenCanvasPanel extends JPanel {
        private static final int MAX_PATH_POINTS = 16;

        private volatile BufferedImage latestFrame;
        private volatile int frameW = 0;
        private volatile int frameH = 0;
        private Rectangle lastFitRect = new Rectangle();

        private boolean dragging = false;
        private long pressTimeMs = 0L;
        private Point pressPx;
        private double startNx;
        private double startNy;
        private double lastAddedNx;
        private double lastAddedNy;
        private final List<double[]> dragNormPoints = new ArrayList<>();

        private double rippleNx = -1;
        private double rippleNy = -1;
        private long rippleStartMs = 0L;
        private final Timer rippleTimer;

        ScreenCanvasPanel() {
            setOpaque(false);
            setFocusable(true);
            setCursor(Cursor.getPredefinedCursor(Cursor.HAND_CURSOR));
            putClientProperty(UiZoom.PROP_SKIP_ZOOM, Boolean.TRUE);

            rippleTimer = new Timer(16, e -> {
                if (System.currentTimeMillis() - rippleStartMs > 280L) {
                    ((Timer) e.getSource()).stop();
                    rippleNx = -1;
                }
                repaint();
            });

            MouseAdapter ma = new MouseAdapter() {
                @Override
                public void mousePressed(MouseEvent e) {
                    requestFocusInWindow();
                    if (!streaming || latestFrame == null || !lastFitRect.contains(e.getPoint())) {
                        return;
                    }
                    double nx = clampNorm((e.getX() - lastFitRect.x) / (double) Math.max(1, lastFitRect.width));
                    double ny = clampNorm((e.getY() - lastFitRect.y) / (double) Math.max(1, lastFitRect.height));

                    if (SwingUtilities.isRightMouseButton(e)) {
                        triggerRipple(nx, ny);
                        sendTouchOrWarn("ACTION|BACK");
                        return;
                    }
                    if (SwingUtilities.isMiddleMouseButton(e)) {
                        triggerRipple(nx, ny);
                        sendTouchOrWarn("ACTION|HOME");
                        return;
                    }
                    if (!SwingUtilities.isLeftMouseButton(e)) {
                        return;
                    }
                    dragging = true;
                    pressTimeMs = System.currentTimeMillis();
                    pressPx = e.getPoint();
                    startNx = nx;
                    startNy = ny;
                    lastAddedNx = nx;
                    lastAddedNy = ny;
                    dragNormPoints.clear();
                    dragNormPoints.add(new double[]{nx, ny});
                    triggerRipple(nx, ny);
                }

                @Override
                public void mouseDragged(MouseEvent e) {
                    if (!dragging || lastFitRect.width <= 0 || lastFitRect.height <= 0) {
                        return;
                    }
                    double nx = clampNorm((e.getX() - lastFitRect.x) / (double) lastFitRect.width);
                    double ny = clampNorm((e.getY() - lastFitRect.y) / (double) lastFitRect.height);
                    double dist = Math.hypot(nx - lastAddedNx, ny - lastAddedNy);
                    if (dist >= 0.015 && dragNormPoints.size() < MAX_PATH_POINTS - 1) {
                        dragNormPoints.add(new double[]{nx, ny});
                        lastAddedNx = nx;
                        lastAddedNy = ny;
                    }
                    repaint();
                }

                @Override
                public void mouseReleased(MouseEvent e) {
                    if (!dragging || !SwingUtilities.isLeftMouseButton(e)) {
                        return;
                    }
                    dragging = false;
                    if (!streaming || lastFitRect.width <= 0 || lastFitRect.height <= 0) {
                        dragNormPoints.clear();
                        repaint();
                        return;
                    }
                    double endNx = clampNorm((e.getX() - lastFitRect.x) / (double) lastFitRect.width);
                    double endNy = clampNorm((e.getY() - lastFitRect.y) / (double) lastFitRect.height);
                    double movedPx = pressPx != null ? Math.hypot(e.getX() - pressPx.x, e.getY() - pressPx.y) : 0.0;
                    long elapsed = Math.max(40L, System.currentTimeMillis() - pressTimeMs);

                    if (!touchControlEnabled) {
                        dragNormPoints.clear();
                        repaint();
                        emitFeedback(Lang.text("Dokunma kontrolü için telefondaki Ekran Yansıtma sayfasından Erişilebilirlik iznini açın.", "Enable accessibility on the Screen mirroring page on your phone."));
                        return;
                    }

                    if (movedPx < 10.0) {
                        if (elapsed >= 420L) {
                            long holdMs = Math.min(1200L, elapsed);
                            transport.sendScreenTouch(String.format(Locale.US, "LONG|%.4f|%.4f|%d", startNx, startNy, holdMs));
                        } else {
                            transport.sendScreenTouch(String.format(Locale.US, "TAP|%.4f|%.4f", startNx, startNy));
                        }
                    } else {
                        dragNormPoints.add(new double[]{endNx, endNy});
                        StringBuilder path = new StringBuilder();
                        long dur = Math.max(90L, Math.min(900L, elapsed));
                        path.append("PATH|").append(dur).append('|');
                        for (int i = 0; i < dragNormPoints.size(); i++) {
                            if (i > 0) {
                                path.append(';');
                            }
                            double[] pt = dragNormPoints.get(i);
                            path.append(String.format(Locale.US, "%.4f,%.4f", pt[0], pt[1]));
                        }
                        transport.sendScreenTouch(path.toString());
                    }
                    triggerRipple(endNx, endNy);
                    dragNormPoints.clear();
                    repaint();
                }

                @Override
                public void mouseWheelMoved(MouseWheelEvent e) {
                    if (!streaming || latestFrame == null || !lastFitRect.contains(e.getPoint())) {
                        return;
                    }
                    int rot = e.getWheelRotation();
                    if (rot == 0) {
                        return;
                    }
                    double nx = clampNorm((e.getX() - lastFitRect.x) / (double) Math.max(1, lastFitRect.width));
                    double ny = clampNorm((e.getY() - lastFitRect.y) / (double) Math.max(1, lastFitRect.height));
                    if (!touchControlEnabled) {
                        emitFeedback(Lang.text("Dokunma kontrolü için telefondan Erişilebilirlik iznini açın.", "Enable accessibility on your phone to control it."));
                        return;
                    }
                    transport.sendScreenTouch(String.format(Locale.US, "SCROLL|%.4f|%.4f|%d", nx, ny, rot));
                    triggerRipple(nx, ny);
                }
            };
            addMouseListener(ma);
            addMouseMotionListener(ma);
            addMouseWheelListener(ma);

            addKeyListener(new KeyAdapter() {
                @Override
                public void keyPressed(KeyEvent e) {
                    if (!streaming || !touchControlEnabled) {
                        return;
                    }
                    switch (e.getKeyCode()) {
                        case KeyEvent.VK_BACK_SPACE -> {
                            transport.sendScreenTouch("KEY|DEL");
                            e.consume();
                        }
                        case KeyEvent.VK_ENTER -> {
                            transport.sendScreenTouch("KEY|ENTER");
                            e.consume();
                        }
                        case KeyEvent.VK_ESCAPE -> {
                            transport.sendScreenTouch("ACTION|BACK");
                            e.consume();
                        }
                        default -> {
                        }
                    }
                }

                @Override
                public void keyTyped(KeyEvent e) {
                    if (!streaming || !touchControlEnabled) {
                        return;
                    }
                    if (e.isControlDown() || e.isAltDown() || e.isMetaDown()) {
                        return;
                    }
                    char ch = e.getKeyChar();
                    if (ch == KeyEvent.CHAR_UNDEFINED || ch < 0x20 || ch == 0x7f) {
                        return;
                    }
                    transport.sendScreenTouch("TEXT|" + ch);
                    e.consume();
                }
            });
        }

        void updateFrame(BufferedImage frame, int w, int h) {
            this.latestFrame = frame;
            this.frameW = w;
            this.frameH = h;
            repaint();
        }

        void clearFrame() {
            this.latestFrame = null;
            this.frameW = 0;
            this.frameH = 0;
            this.dragNormPoints.clear();
            repaint();
        }

        private void triggerRipple(double nx, double ny) {
            rippleNx = nx;
            rippleNy = ny;
            rippleStartMs = System.currentTimeMillis();
            rippleTimer.restart();
        }

        @Override
        protected void paintComponent(Graphics g) {
            super.paintComponent(g);
            Graphics2D g2 = (Graphics2D) g.create();
            g2.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);

            int pw = getWidth();
            int ph = getHeight();

            if (poppedOut) {
                g2.setColor(Theme.BG_SHELL);
                g2.fillRect(0, 0, pw, ph);
            } else {
                g2.setColor(Theme.BG_CARD);
                g2.fillRoundRect(0, 0, pw, ph, 46, 46);
            }

            BufferedImage img = latestFrame;
            if (streaming && img != null && frameW > 0 && frameH > 0) {
                int pad = poppedOut ? 4 : 14;
                int availW = Math.max(40, pw - pad * 2);
                int availH = Math.max(40, ph - pad * 2);
                double scale = Math.min(availW / (double) frameW, availH / (double) frameH);
                int drawW = Math.max(1, (int) Math.round(frameW * scale));
                int drawH = Math.max(1, (int) Math.round(frameH * scale));
                int drawX = (pw - drawW) / 2;
                int drawY = (ph - drawH) / 2;
                lastFitRect = new Rectangle(drawX, drawY, drawW, drawH);

                int corner = poppedOut ? 10 : 14;
                if (!poppedOut) {
                    // Telefon cercevesi
                    g2.setColor(Theme.BG_SHELL);
                    g2.fillRoundRect(drawX - 4, drawY - 4, drawW + 8, drawH + 8, 18, 18);
                }

                g2.setClip(new RoundRectangle2D.Float(drawX, drawY, drawW, drawH, corner, corner));
                g2.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BILINEAR);
                g2.drawImage(img, drawX, drawY, drawW, drawH, null);

                // Surukleme izi
                if (dragging && dragNormPoints.size() >= 2) {
                    g2.setColor(new Color(255, 171, 119, 175));
                    g2.setStroke(new BasicStroke(3f, BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND));
                    for (int i = 1; i < dragNormPoints.size(); i++) {
                        int x1 = drawX + (int) Math.round(dragNormPoints.get(i - 1)[0] * drawW);
                        int y1 = drawY + (int) Math.round(dragNormPoints.get(i - 1)[1] * drawH);
                        int x2 = drawX + (int) Math.round(dragNormPoints.get(i)[0] * drawW);
                        int y2 = drawY + (int) Math.round(dragNormPoints.get(i)[1] * drawH);
                        g2.drawLine(x1, y1, x2, y2);
                    }
                }

                // Tiklama halkasi
                if (rippleNx >= 0 && rippleNy >= 0) {
                    long age = System.currentTimeMillis() - rippleStartMs;
                    if (age <= 280L) {
                        float t = age / 280f;
                        int rx = drawX + (int) Math.round(rippleNx * drawW);
                        int ry = drawY + (int) Math.round(rippleNy * drawH);
                        int rad = Math.round(10 + 18 * t);
                        int alpha = Math.max(0, Math.min(255, Math.round((1f - t) * 200)));
                        g2.setColor(new Color(255, 171, 119, alpha));
                        g2.setStroke(new BasicStroke(2f));
                        g2.drawOval(rx - rad, ry - rad, rad * 2, rad * 2);
                    }
                }

                g2.setClip(null);
                g2.setColor(Theme.BORDER);
                g2.setStroke(new BasicStroke(1.2f));
                g2.drawRoundRect(drawX - 1, drawY - 1, drawW + 2, drawH + 2, corner, corner);
            } else {
                lastFitRect = new Rectangle();
                paintEmptyOverlay(g2, pw, ph);
            }

            g2.dispose();
        }

        private void paintEmptyOverlay(Graphics2D g2, int pw, int ph) {
            int h = Math.max(0, Math.min(ph / 3, 200));
            int baseline = (ph + h) / 2;
            Karo.paintArt(g2, "screen", 10, baseline - h - 36, pw - 20, h);
            String titleText;
            String subText;
            if (!connected) {
                titleText = Lang.text("Telefon bağlı değil", "Phone disconnected");
                subText = Lang.text("Yansıtmak için telefonunu Wi-Fi üzerinden bağla.", "Connect your phone over Wi-Fi for mirroring.");
            } else if (connectionMode == ConnectionMode.BLUETOOTH) {
                titleText = Lang.text("Wi-Fi Bağlantısı Gerekli", "Wi-Fi required");
                subText = Lang.text("Yansıtma için Wi-Fi bağlantısına geç.", "Switch to Wi-Fi to mirror your screen.");
            } else if (Boolean.FALSE.equals(cachedFfmpegAvailable)) {
                titleText = Lang.text("ffmpeg Bulunamadı", "ffmpeg not found");
                boolean win = System.getProperty("os.name", "").toLowerCase(Locale.ROOT).contains("win");
                subText = win
                        ? Lang.text("H.264 video çözümü için Windows'ta ffmpeg kurun: winget install Gyan.FFmpeg", "Install ffmpeg for H.264 decoding on Windows with winget install Gyan.FFmpeg")
                        : Lang.text("H.264 video çözümü için sistemde ffmpeg paketi kurulu olmalıdır.", "Install ffmpeg to decode H.264 video.");
            } else if (pendingApproval) {
                titleText = Lang.text("Onay Bekleniyor", "Waiting for approval");
                subText = Lang.text("Telefonda açılan 'Ekran kaydı / yayın' penceresinde izin verin.", "Accept the screen recording prompt on your phone.");
            } else {
                titleText = Lang.text("Telefon Ekranı Hazır", "Phone screen ready");
                subText = Lang.text("Görüntü kalitesini seç ve yansıtmayı başlat.", "Select quality and start mirroring.");
            }

            int maxTextW = Math.max(100, Math.min(440, pw - 28));
            int midY = baseline;
            g2.setFont(Theme.FONT_SECTION);
            g2.setColor(Theme.TEXT_PRIMARY);
            int nextLine = drawCenteredWrappedText(g2, titleText, pw / 2, Math.max(28, midY - 12), maxTextW);

            g2.setFont(Theme.FONT_SMALL);
            g2.setColor(Theme.TEXT_SECONDARY);
            drawCenteredWrappedText(g2, subText, pw / 2, nextLine + Theme.scaled(5), maxTextW);
        }

        private int drawCenteredWrappedText(Graphics2D g2, String text, int centerX, int startY, int maxWidth) {
            String[] words = text.split("\\s+");
            StringBuilder line = new StringBuilder();
            int y = startY;
            int lineHeight = g2.getFontMetrics().getHeight() + 2;
            for (String w : words) {
                String candidate = line.isEmpty() ? w : (line + " " + w);
                if (g2.getFontMetrics().stringWidth(candidate) > maxWidth && !line.isEmpty()) {
                    String s = line.toString();
                    g2.drawString(s, centerX - g2.getFontMetrics().stringWidth(s) / 2, y);
                    y += lineHeight;
                    line = new StringBuilder(w);
                } else {
                    line = new StringBuilder(candidate);
                }
            }
            if (!line.isEmpty()) {
                String s = line.toString();
                g2.drawString(s, centerX - g2.getFontMetrics().stringWidth(s) / 2, y);
            }
            return y + lineHeight;
        }

        private double clampNorm(double v) {
            return Math.max(0.0, Math.min(1.0, v));
        }
    }

    /**
     * Ayri yansitma penceresinin altindaki ince kontrol seridi icin vektor ikon butonu.
     */
    private static final class PopoutIconButton extends JButton {
        enum IconKind {
            BACK,
            HOME,
            RECENTS,
            NOTIFICATIONS,
            LOCK,
            PLAY,
            STOP,
            PIN,
            QUALITY,
            DOCK_BACK
        }

        private IconKind kind;
        private boolean hovered = false;
        private Color accentColor = null;
        private boolean activeTint = false;

        PopoutIconButton(IconKind kind, String tooltip) {
            this.kind = kind;
            setToolTipText(tooltip);
            setPreferredSize(new Dimension(32, 30));
            setMinimumSize(new Dimension(32, 30));
            setFocusPainted(false);
            setBorderPainted(false);
            setContentAreaFilled(false);
            setOpaque(false);
            setCursor(Cursor.getPredefinedCursor(Cursor.HAND_CURSOR));
            putClientProperty(UiZoom.PROP_SKIP_ZOOM, Boolean.TRUE);
            addMouseListener(new MouseAdapter() {
                @Override
                public void mouseEntered(MouseEvent e) {
                    if (isEnabled()) {
                        hovered = true;
                        repaint();
                    }
                }

                @Override
                public void mouseExited(MouseEvent e) {
                    hovered = false;
                    repaint();
                }
            });
        }

        void setIconKind(IconKind kind) {
            this.kind = kind;
            repaint();
        }

        void setAccentState(Color accentColor, boolean activeTint) {
            this.accentColor = accentColor;
            this.activeTint = activeTint;
            repaint();
        }

        @Override
        protected void paintComponent(Graphics g) {
            Graphics2D g2 = (Graphics2D) g.create();
            g2.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
            g2.setRenderingHint(RenderingHints.KEY_STROKE_CONTROL, RenderingHints.VALUE_STROKE_PURE);

            int w = getWidth();
            int h = getHeight();
            if (activeTint && accentColor != null) {
                int alpha = hovered ? 62 : 42;
                g2.setColor(new Color(accentColor.getRed(), accentColor.getGreen(), accentColor.getBlue(), alpha));
                g2.fillRoundRect(1, 1, w - 2, h - 2, 7, 7);
            } else if (hovered) {
                g2.setColor(Theme.BG_CARD_ALT);
                g2.fillRoundRect(1, 1, w - 2, h - 2, 7, 7);
            }

            Color fg;
            if (!isEnabled()) {
                fg = Theme.TEXT_MUTED;
            } else if (activeTint && accentColor != null) {
                fg = accentColor;
            } else if (hovered) {
                fg = Theme.TEXT_PRIMARY;
            } else {
                fg = Theme.TEXT_SECONDARY;
            }
            g2.setColor(fg);
            g2.setStroke(new BasicStroke(1.55f, BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND));

            int cx = w / 2;
            int cy = h / 2;
            switch (kind) {
                case BACK -> {
                    g2.drawLine(cx + 3, cy - 5, cx - 3, cy);
                    g2.drawLine(cx - 3, cy, cx + 3, cy + 5);
                }
                case HOME -> g2.drawOval(cx - 5, cy - 5, 10, 10);
                case RECENTS -> g2.drawRoundRect(cx - 5, cy - 5, 10, 10, 3, 3);
                case NOTIFICATIONS -> {
                    g2.drawLine(cx - 5, cy - 4, cx + 5, cy - 4);
                    g2.drawLine(cx - 4, cy, cx, cy + 4);
                    g2.drawLine(cx, cy + 4, cx + 4, cy);
                }
                case LOCK -> {
                    g2.drawRoundRect(cx - 4, cy - 1, 8, 6, 2, 2);
                    g2.drawArc(cx - 3, cy - 5, 6, 6, 0, 180);
                }
                case PLAY -> {
                    java.awt.Polygon tri = new java.awt.Polygon(
                            new int[]{cx - 3, cx - 3, cx + 5},
                            new int[]{cy - 5, cy + 5, cy},
                            3
                    );
                    g2.fillPolygon(tri);
                }
                case STOP -> g2.fillRoundRect(cx - 4, cy - 4, 8, 8, 2, 2);
                case PIN -> {
                    g2.drawLine(cx - 3, cy - 5, cx + 3, cy - 5);
                    g2.drawLine(cx - 2, cy - 5, cx - 2, cy);
                    g2.drawLine(cx + 2, cy - 5, cx + 2, cy);
                    g2.drawLine(cx - 4, cy, cx + 4, cy);
                    g2.drawLine(cx, cy, cx, cy + 5);
                }
                case QUALITY -> {
                    g2.drawLine(cx - 5, cy - 3, cx + 5, cy - 3);
                    g2.drawLine(cx - 5, cy + 3, cx + 5, cy + 3);
                    g2.fillOval(cx - 3, cy - 5, 4, 4);
                    g2.fillOval(cx + 1, cy + 1, 4, 4);
                }
                case DOCK_BACK -> {
                    g2.drawRoundRect(cx - 6, cy - 5, 12, 10, 3, 3);
                    g2.drawLine(cx + 2, cy - 1, cx - 2, cy + 3);
                    g2.drawLine(cx - 2, cy + 3, cx + 2, cy + 3);
                    g2.drawLine(cx - 2, cy + 3, cx - 2, cy - 1);
                }
            }
            g2.dispose();
        }
    }
}
