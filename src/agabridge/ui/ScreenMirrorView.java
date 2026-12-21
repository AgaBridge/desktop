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
        JPanel group = Karo.stack(Karo.hero("Ekran", "Telefonu yansıt", "screen"),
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
                "Yansıtmayı başlat",
                Theme.ACCENT,
                Theme.ACCENT_HOVER,
                Theme.PILL_ACTIVE_FG,
                10,
                Theme.FONT_SMALL_BOLD
        );
        startStopBtn.setMinHeight(30);
        startStopBtn.setMargin(new Insets(5, 13, 5, 13));
        startStopBtn.addActionListener(e -> handleStartStopClicked());
        card.add(Karo.label("Görüntü kalitesi", Theme.FONT_SECTION, Theme.TEXT_PRIMARY), BorderLayout.NORTH);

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
        streamBadgeLabel = new JLabel("Hazır · AES-256 H.264");
        streamBadgeLabel.setFont(Theme.FONT_SMALL);
        streamBadgeLabel.setForeground(Theme.TEXT_SECONDARY);
        streamBadge.add(streamBadgeLabel);

        touchBadge = new RoundedPanel(10, Theme.WARNING_BG, Theme.WARNING, new FlowLayout(FlowLayout.CENTER, 8, 4));
        touchBadgeLabel = new JLabel("Yalnızca izleme");
        touchBadgeLabel.setFont(Theme.FONT_SMALL);
        touchBadgeLabel.setForeground(Theme.WARNING);
        touchBadge.add(touchBadgeLabel);

        popOutBtn = new StyledButton(
                "Ayrı pencerede aç",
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
        card.add(Karo.label("Telefon tuşları", Theme.FONT_SECTION, Theme.TEXT_PRIMARY), BorderLayout.NORTH);
        JPanel nav = Karo.panel(new java.awt.GridLayout(0, 2, 6, 6));
        nav.add(createNavButton("Geri", "ACTION|BACK"));
        nav.add(createNavButton("Ana ekran", "ACTION|HOME"));
        nav.add(createNavButton("Son açılanlar", "ACTION|RECENTS"));
        nav.add(createNavButton("Bildirimler", "ACTION|NOTIFICATIONS"));
        nav.add(createNavButton("Kilit", "ACTION|LOCK"));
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

        JLabel title = new JLabel("Ekran yansıtma ayrı pencerede açık");
        title.setFont(Theme.FONT_SECTION);
        title.setForeground(Theme.TEXT_PRIMARY);
        title.setAlignmentX(Component.CENTER_ALIGNMENT);

        JLabel sub = new JLabel("<html><div style='text-align:center;'>Yayın kesilmeden pencereyi taşıyabilir, yeniden boyutlandırabilir veya geri alabilirsiniz.</div></html>");
        sub.setFont(Theme.FONT_SMALL);
        sub.setForeground(Theme.TEXT_SECONDARY);
        sub.setHorizontalAlignment(SwingConstants.CENTER);
        sub.setAlignmentX(Component.CENTER_ALIGNMENT);
        sub.setMinimumSize(new Dimension(0, 0));

        JPanel actions = new JPanel(new WrapLayout(FlowLayout.CENTER, 10, 6));
        actions.setOpaque(false);

        StyledButton bringFrontBtn = new StyledButton(
                "Öne getir",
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
                "Ana pencereye al",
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
                    emitFeedback(String.format(Locale.US, "Ekran yansıtma başladı (%dx%d · %d fps).", width, height, fps));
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
                emitFeedback("Telefondaki ekran paylaşımı onayını kabul edin.");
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
                            ? "Telefonda dokunma kontrolü açıldı."
                            : "Telefonda dokunma kontrolü kapatıldı (sadece izleme).");
                }
            }
            case "STOPPED" -> {
                pendingApproval = false;
                streaming = false;
                mirrorService.stopStream();
                screenCanvas.clearFrame();
                refreshUiState();
                if (parts.length >= 3 && !parts[2].isBlank()) {
                    emitFeedback(parts[2]);
                }
            }
            case "ERROR" -> {
                pendingApproval = false;
                streaming = false;
                mirrorService.stopStream();
                screenCanvas.clearFrame();
                refreshUiState();
                if (parts.length >= 3 && !parts[2].isBlank()) {
                    emitFeedback(parts[2]);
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
            emitFeedback("Yeni kalite bir sonraki yansıtma başlatıldığında uygulanacak (" + preset.label + ").");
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
            emitFeedback("Ekran yansıtma durduruldu.");
            return;
        }
        if (!connected) {
            emitFeedback("Ekran yansıtma için önce telefonu bağlayın.");
            return;
        }
        if (connectionMode == ConnectionMode.BLUETOOTH) {
            emitFeedback("Ekran yansıtma yalnızca Wi-Fi bağlantısında kullanılabilir.");
            return;
        }
        boolean hasFfmpeg = cachedFfmpegAvailable != null ? cachedFfmpegAvailable : mirrorService.isFfmpegAvailable();
        cachedFfmpegAvailable = hasFfmpeg;
        if (!hasFfmpeg) {
            boolean win = System.getProperty("os.name", "").toLowerCase(Locale.ROOT).contains("win");
            emitFeedback(win
                    ? "Sistemde ffmpeg bulunamadı. Kurulum: winget install Gyan.FFmpeg"
                    : "Sistemde ffmpeg bulunamadı.");
            refreshUiState();
            return;
        }

        String cmd = "START|" + selectedPreset.maxSize + "|" + selectedPreset.bitrateKbps + "|" + selectedPreset.fps;
        if (transport.sendScreenControl(cmd)) {
            pendingApproval = true;
            refreshUiState();
            emitFeedback("Telefondan ekran paylaşımı onayı bekleniyor...");
        } else {
            emitFeedback("Yansıtma isteği telefona gönderilemedi.");
        }
    }

    private void sendTouchOrWarn(String payload) {
        if (!connected) {
            emitFeedback("Önce telefon bağlantısı kurun.");
            return;
        }
        if (!touchControlEnabled) {
            emitFeedback("Dokunma kontrolü için telefondaki Ekran Yansıtma sayfasından Erişilebilirlik iznini açın.");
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

        popoutFrame = new JFrame("AgaBridge — Telefon Ekranı");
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

        PopoutIconButton backBtn = new PopoutIconButton(PopoutIconButton.IconKind.BACK, "Geri (Sağ tık)");
        backBtn.addActionListener(e -> sendTouchOrWarn("ACTION|BACK"));

        PopoutIconButton homeBtn = new PopoutIconButton(PopoutIconButton.IconKind.HOME, "Ana Ekran (Orta tık)");
        homeBtn.addActionListener(e -> sendTouchOrWarn("ACTION|HOME"));

        PopoutIconButton recentsBtn = new PopoutIconButton(PopoutIconButton.IconKind.RECENTS, "Son Uygulamalar");
        recentsBtn.addActionListener(e -> sendTouchOrWarn("ACTION|RECENTS"));

        PopoutIconButton notifsBtn = new PopoutIconButton(PopoutIconButton.IconKind.NOTIFICATIONS, "Bildirim Paneli");
        notifsBtn.addActionListener(e -> sendTouchOrWarn("ACTION|NOTIFICATIONS"));

        PopoutIconButton lockBtn = new PopoutIconButton(PopoutIconButton.IconKind.LOCK, "Ekranı Kilitle");
        lockBtn.addActionListener(e -> sendTouchOrWarn("ACTION|LOCK"));

        JPanel divider = new JPanel();
        divider.setBackground(Theme.BORDER);
        divider.setPreferredSize(new Dimension(1, 18));

        popoutStartStopBtn = new PopoutIconButton(PopoutIconButton.IconKind.PLAY, "Yansıtmayı başlat");
        popoutStartStopBtn.addActionListener(e -> handleStartStopClicked());

        popoutPinBtn = new PopoutIconButton(PopoutIconButton.IconKind.PIN, "Her Zaman Üstte");
        popoutPinBtn.addActionListener(e -> toggleAlwaysOnTop());

        popoutQualityBtn = new PopoutIconButton(PopoutIconButton.IconKind.QUALITY, "Kalite ve Durum");
        popoutQualityBtn.addActionListener(e -> showPopoutQualityMenu());

        PopoutIconButton dockBackBtn = new PopoutIconButton(PopoutIconButton.IconKind.DOCK_BACK, "Ana pencereye al");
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
                : (pendingApproval ? "Telefondan onay bekleniyor" : "Hazır · AES-256 H.264");
        String touchStatus = touchControlEnabled ? "Dokunma kontrolü açık" : "Sadece izleme";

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

        stack.add(Karo.hero("Kalite", "", "screen"));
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
            popoutFrame.setTitle("AgaBridge · Onay Bekleniyor");
        } else {
            popoutFrame.setTitle("AgaBridge — Telefon Ekranı");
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
            startStopBtn.setText("Durdur");
            startStopBtn.setColors(Theme.DANGER_HOVER, Theme.DANGER_HOVER.darker(), Theme.TEXT_PRIMARY);
            startStopBtn.setEnabled(true);
        } else if (pendingApproval) {
            startStopBtn.setText("İsteği iptal et");
            startStopBtn.setColors(Theme.BG_INPUT, Theme.BG_CARD_ALT, Theme.WARNING);
            startStopBtn.setEnabled(true);
        } else {
            startStopBtn.setText("Yansıtmayı başlat");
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
            streamBadgeLabel.setText("Onay bekleniyor");
        } else {
            streamBadge.setBackground(Theme.BG_INPUT);
            streamBadge.setBorderColor(Theme.BORDER_SUBTLE);
            streamBadgeLabel.setForeground(Theme.TEXT_SECONDARY);
            streamBadgeLabel.setText("Hazır · AES-256 H.264");
        }

        if (touchControlEnabled) {
            touchBadge.setBackground(Theme.SUCCESS_BG);
            touchBadge.setBorderColor(Theme.SUCCESS);
            touchBadgeLabel.setForeground(Theme.SUCCESS);
            touchBadgeLabel.setText("Dokunma Açık");
        } else {
            touchBadge.setBackground(Theme.WARNING_BG);
            touchBadge.setBorderColor(Theme.WARNING);
            touchBadgeLabel.setForeground(Theme.WARNING);
            touchBadgeLabel.setText("Yalnızca izleme");
        }

        popOutBtn.setText(poppedOut ? "Ana pencereye al" : "Ayrı pencerede aç");

        if (popoutStartStopBtn != null) {
            if (streaming) {
                popoutStartStopBtn.setIconKind(PopoutIconButton.IconKind.STOP);
                popoutStartStopBtn.setAccentState(Theme.DANGER, true);
                popoutStartStopBtn.setToolTipText("Yansıtmayı Durdur");
                popoutStartStopBtn.setEnabled(true);
            } else if (pendingApproval) {
                popoutStartStopBtn.setIconKind(PopoutIconButton.IconKind.STOP);
                popoutStartStopBtn.setAccentState(Theme.WARNING, true);
                popoutStartStopBtn.setToolTipText("Onayı İptal Et");
                popoutStartStopBtn.setEnabled(true);
            } else {
                popoutStartStopBtn.setIconKind(PopoutIconButton.IconKind.PLAY);
                popoutStartStopBtn.setAccentState(Theme.ACCENT, true);
                popoutStartStopBtn.setToolTipText("Yansıtmayı başlat");
                popoutStartStopBtn.setEnabled(connected && connectionMode != ConnectionMode.BLUETOOTH);
            }
        }
        if (popoutPinBtn != null) {
            popoutPinBtn.setAccentState(alwaysOnTop ? Theme.ACCENT : null, alwaysOnTop);
            popoutPinBtn.setToolTipText(alwaysOnTop ? "Üstte Sabit (Kapat)" : "Her Zaman Üstte Tut");
        }
        updatePopoutTitle();

        screenCanvas.repaint();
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
                        emitFeedback("Dokunma kontrolü için telefondaki Ekran Yansıtma sayfasından Erişilebilirlik iznini açın.");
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
                        emitFeedback("Dokunma kontrolü için telefondan Erişilebilirlik iznini açın.");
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
                titleText = "Telefon bağlı değil";
                subText = "Yansıtmak için telefonunu Wi-Fi üzerinden bağla.";
            } else if (connectionMode == ConnectionMode.BLUETOOTH) {
                titleText = "Wi-Fi Bağlantısı Gerekli";
                subText = "Yansıtma için Wi-Fi bağlantısına geç.";
            } else if (Boolean.FALSE.equals(cachedFfmpegAvailable)) {
                titleText = "ffmpeg Bulunamadı";
                boolean win = System.getProperty("os.name", "").toLowerCase(Locale.ROOT).contains("win");
                subText = win
                        ? "H.264 video çözümü için Windows'ta ffmpeg kurun: winget install Gyan.FFmpeg"
                        : "H.264 video çözümü için sistemde ffmpeg paketi kurulu olmalıdır.";
            } else if (pendingApproval) {
                titleText = "Onay Bekleniyor";
                subText = "Telefonda açılan 'Ekran kaydı / yayın' penceresinde izin verin.";
            } else {
                titleText = "Telefon Ekranı Hazır";
                subText = "Görüntü kalitesini seç ve yansıtmayı başlat.";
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
