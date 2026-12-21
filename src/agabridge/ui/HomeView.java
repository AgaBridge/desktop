package agabridge.ui;

import agabridge.model.ClipboardItem;
import agabridge.model.ConnectionMode;
import agabridge.model.ConnectionState;
import agabridge.model.NotificationItem;
import agabridge.protocol.PairingPayload;
import java.awt.BasicStroke;
import java.awt.BorderLayout;
import java.awt.CardLayout;
import java.awt.Color;
import java.awt.Component;
import java.awt.Cursor;
import java.awt.Dimension;
import java.awt.FlowLayout;
import java.awt.GradientPaint;
import java.awt.Graphics;
import java.awt.Graphics2D;
import java.awt.GridBagLayout;
import java.awt.GridLayout;
import java.awt.Insets;
import java.awt.RenderingHints;
import java.awt.event.MouseAdapter;
import java.awt.event.MouseEvent;
import java.awt.geom.Ellipse2D;
import java.awt.geom.Path2D;
import java.awt.geom.RoundRectangle2D;
import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.util.Base64;
import java.util.List;
import java.util.Locale;
import java.util.function.Consumer;
import javax.imageio.ImageIO;
import javax.swing.Box;
import javax.swing.BoxLayout;
import javax.swing.JButton;
import javax.swing.JComponent;
import javax.swing.JLabel;
import javax.swing.JPanel;
import javax.swing.JScrollPane;
import javax.swing.Timer;
import javax.swing.border.EmptyBorder;

/**
 * Karo ana ekranı ve bağlantıya göre eşleştirme veya canlı kontrol paneli.
 */
public class HomeView extends JPanel {
    private final KaroPages pages = new KaroPages();
    private final KaroPanel tiles;
    private static final String CARD_QR = "QR";
    private static final String CARD_BT = "BT";
    private static final String CARD_CONNECTED = "CONNECTED";

    private static final String BT_QR_READY = "BT_QR_READY";
    private static final String BT_QR_WAIT = "BT_QR_WAIT";

    private final Runnable openClipboardAction;
    private final Runnable openFilesAction;
    private final Runnable openNotificationsAction;
    private final Runnable openScreenAction;
    private final Runnable openMouseAction;
    private final Runnable openGamepadAction;
    private final Runnable onRegeneratePairing;
    private final Consumer<String> onCopyText;
    private final Runnable onSendDesktopClipboard;
    private final Runnable onDisconnect;
    private final Consumer<String> onMediaCommand;

    private String currentPairingCode = "000-000";
    private PairingPayload lastPayload;
    private boolean lastBtAvailable = false;
    private String lastBtStatusText = Lang.text("Bluetooth hazırlanıyor...", "Preparing Bluetooth...");
    private String lastBtAddress = "";
    private ClipboardItem latestClipboardItem;

    private final CardLayout modeCards = new CardLayout();
    private final JPanel modePanel = Karo.panel(modeCards);
    private final JLabel device = Karo.label("", Theme.FONT_TITLE, Theme.TEXT_PRIMARY);
    private final JLabel connection = Karo.label(Lang.text("● Bağlı", "● Connected"), Theme.FONT_BODY_BOLD, Theme.SUCCESS);
    private final JLabel connectionValue = Karo.label("—", Theme.FONT_BODY_BOLD, Theme.TEXT_PRIMARY);
    private final JLabel batteryValue = Karo.label("—", Theme.FONT_BODY_BOLD, Theme.TEXT_PRIMARY);
    private final JLabel latencyValue = Karo.label("—", Theme.FONT_BODY_BOLD, Theme.TEXT_PRIMARY);
    private final JLabel transferValue = Karo.label(Lang.text("Yok", "None"), Theme.FONT_BODY_BOLD, Theme.TEXT_PRIMARY);
    private final JLabel screenHint = Karo.label(Lang.text("Ekran yansıtma için Wi-Fi gerekli", "Wi-Fi required for mirroring"), Theme.FONT_SMALL, Theme.WARNING);
    private JLabel recentNotifsTitle;
    private Runnable chooseFileAction;
    private final JLabel status = Karo.label("", Theme.FONT_SMALL, Theme.TEXT_MUTED);
    private final JLabel endpointLabel = Karo.label("", Theme.FONT_BODY, Theme.TEXT_SECONDARY);
    private final JLabel pairingCodeLabel = Karo.label("", Theme.monoFont(java.awt.Font.BOLD, 36), Theme.ACCENT);
    private final QrCodePanel qrCodePanel = new QrCodePanel("agabridge://pair", 262);
    private final QrCodePanel btQrCodePanel = new QrCodePanel("agabridge://pair?mode=bt", 262);
    private final CardLayout btQrCards = new CardLayout();
    private final JPanel btQrSlotPanel = Karo.panel(btQrCards);
    private final JLabel btQrCaptionLabel = Karo.label("", Theme.FONT_SMALL, Theme.TEXT_SECONDARY);
    private final JLabel btQrWaitTitleLabel = Karo.label("", Theme.FONT_SECTION, Theme.TEXT_PRIMARY);
    private final JLabel btStatusTextLabel = Karo.label("", Theme.FONT_SMALL, Theme.TEXT_MUTED);
    private final JLabel btStatusDotLabel = Karo.label("●", Theme.FONT_SMALL, Theme.WARNING);
    private final SegmentedControl modeSwitcher;
    private final StyledButton heroScreenBtn = new StyledButton(Lang.text("Ekranı yansıt", "Mirror screen"), Theme.ACCENT, Theme.ACCENT_HOVER, Theme.PILL_ACTIVE_FG);
    private final JScrollPane dashboard;
    private final JPanel instructions = Karo.panel(new CardLayout());

    // Medya
    private HeroMediaCard mediaCard;
    private AlbumArtView albumArtView;
    private JLabel mediaBadgeDot;
    private JLabel mediaPlayerLabel;
    private JLabel mediaTitleLabel;
    private JLabel mediaSubtitleLabel;
    private MediaSeekBar mediaSeekBar;
    private JLabel mediaPosLabel;
    private JLabel mediaDurLabel;
    private JPanel mediaSeekRow;
    private JPanel mediaControlsPanel;
    private CircleMediaButton mediaPlayPauseBtn;

    // Son pano
    private RoundedPanel lastClipSourceBadge;
    private JLabel lastClipSourceLabel;
    private JLabel lastClipTimeLabel;
    private JLabel lastClipBodyLabel;
    private StyledButton lastClipCopyBtn;

    // Bildirimler
    private JPanel recentNotifsList;

    private boolean mediaActive = false;
    private boolean mediaPlaying = false;
    private long mediaDurationMs = 0L;
    private long mediaPositionMs = 0L;
    private long mediaLastSyncWallMs = 0L;
    private final Timer mediaTickTimer;

    public HomeView(
            Runnable openClipboardAction,
            Runnable openFilesAction,
            Runnable openNotificationsAction,
            Runnable openScreenAction,
            Runnable openMouseAction,
            Runnable openGamepadAction,
            Runnable openSettingsAction,
            Consumer<ConnectionMode> onModeSelected,
            Runnable onRegeneratePairing,
            Consumer<String> onCopyText,
            Runnable onSendDesktopClipboard,
            Runnable onDisconnect,
            Consumer<String> onMediaCommand
    ) {
        this.openClipboardAction = openClipboardAction;
        this.openFilesAction = openFilesAction;
        this.chooseFileAction = openFilesAction;
        this.openNotificationsAction = openNotificationsAction;
        this.openScreenAction = openScreenAction;
        this.openMouseAction = openMouseAction;
        this.openGamepadAction = openGamepadAction;
        this.onRegeneratePairing = onRegeneratePairing;
        this.onCopyText = onCopyText;
        this.onSendDesktopClipboard = onSendDesktopClipboard;
        this.onDisconnect = onDisconnect;
        this.onMediaCommand = onMediaCommand;

        setOpaque(false);
        setLayout(new BorderLayout());
        add(pages);
        setBorder(new EmptyBorder(4, 22, 20, 22));
        modeSwitcher = new SegmentedControl(List.of("Wi-Fi", "Bluetooth"),
                index -> onModeSelected.accept(index == 0 ? ConnectionMode.QR_WIFI : ConnectionMode.BLUETOOTH));
        dashboard = buildDashboard();
        modePanel.add(buildPairing(), CARD_QR);
        modePanel.add(dashboard, CARD_CONNECTED);
        tiles = new KaroPanel(() -> {
            pages.select("details");
            dashboard.getVerticalScrollBar().setValue(0);
        }, openFilesAction, openClipboardAction, openScreenAction, openMouseAction,
                openGamepadAction, openNotificationsAction, openSettingsAction, () -> onMediaCommand.accept("PLAY_PAUSE"));
        pages.add(Karo.scroll(tiles), "tiles");
        pages.select("tiles");

        JPanel details = Karo.panel(new BorderLayout(0, 12));
        JPanel heading = Karo.panel(new BorderLayout());
        StyledButton back = new StyledButton(Lang.text("‹  Ana sayfa", "‹  Home"), Theme.BG_CARD, Theme.BG_CARD_ALT, Theme.ACCENT);
        back.addActionListener(e -> showTiles());
        heading.add(back, BorderLayout.WEST);
        heading.add(modeSwitcher, BorderLayout.EAST);
        status.setHorizontalAlignment(JLabel.CENTER);
        heading.add(status);
        details.add(heading, BorderLayout.NORTH);
        details.add(modePanel);
        pages.add(details, "details");
        updateLatestItem(null);
        updatePhoneNotifications(List.of());
        mediaTickTimer = new Timer(1000, e -> tickMediaProgress());
    }

    void setUnread(int count) {
        tiles.setUnread(count);
        if (recentNotifsTitle != null) {
            recentNotifsTitle.setText(count > 0 ? Lang.text("Son bildirimler · ", "Recent notifications · ") + count + Lang.text(" yeni", " new") : Lang.text("Son bildirimler", "Recent notifications"));
        }
    }

    void setTransfer(int progress) {
        tiles.setTransfer(progress);
        transferValue.setText(progress < 0 ? Lang.text("Yok", "None") : "%" + Math.min(100, progress));
    }

    void setBattery(int percent) {
        tiles.setBattery(percent);
        batteryValue.setText(percent < 0 ? "—" : "%" + percent);
        batteryValue.setToolTipText(percent < 0 ? Lang.text("Telefondan henüz pil bilgisi gelmedi", "Waiting for phone battery level") : null);
    }

    void setLatency(double milliseconds, boolean enabled) {
        latencyValue.setText(!enabled ? Lang.text("Kapalı", "Off") : milliseconds < 0 ? "—"
                : String.format(Locale.forLanguageTag("tr-TR"), "%.1f ms", milliseconds));
    }

    void setChooseFileAction(Runnable action) {
        chooseFileAction = action;
    }

    public void showTiles() {
        pages.select("tiles");
    }

    public void refreshResponsiveLayout() {
        revalidate();
        repaint();
    }

    private JScrollPane buildPairing() {
        JPanel code = Karo.card(new BorderLayout(0, 12));
        code.add(Karo.label(Lang.text("Eşleştirme kodu", "Pairing code"), Theme.FONT_SECTION, Theme.TEXT_PRIMARY), BorderLayout.NORTH);
        pairingCodeLabel.setCursor(Cursor.getPredefinedCursor(Cursor.HAND_CURSOR));
        pairingCodeLabel.setToolTipText(Lang.text("Kodu kopyala", "Copy code"));
        pairingCodeLabel.addMouseListener(new MouseAdapter() {
            @Override public void mouseClicked(MouseEvent e) { onCopyText.accept(currentPairingCode); }
        });
        JPanel actions = Karo.panel(new GridLayout(1, 2, 8, 0));
        StyledButton copy = new StyledButton(Lang.text("Kodu kopyala", "Copy code"), Theme.ACCENT, Theme.ACCENT_HOVER, Theme.PILL_ACTIVE_FG);
        copy.addActionListener(e -> onCopyText.accept(currentPairingCode));
        StyledButton renew = new StyledButton(Lang.text("Yeni kod", "New code"), Theme.BG_CARD_ALT, Theme.BORDER, Theme.TEXT_PRIMARY);
        renew.addActionListener(e -> onRegeneratePairing.run());
        actions.add(copy);
        actions.add(renew);
        code.add(pairingCodeLabel);
        code.add(actions, BorderLayout.SOUTH);

        JPanel left = Karo.stack(Karo.hero(Lang.text("Telefonunu bağla", "Connect your phone"), Lang.text("AgaBridge ile eşleştir", "Pair with AgaBridge"), "pair"), code);
        JPanel wifi = Karo.card(new BorderLayout(0, 14));
        wifi.add(new WrapLabel(Lang.text("Telefonu aynı ağa bağla ve AgaBridge ile QR kodunu tara.", "Connect your phone to the same network and scan the QR code with AgaBridge."),
                Theme.FONT_SECTION, Theme.TEXT_PRIMARY), BorderLayout.NORTH);
        JPanel qr = Karo.panel(new GridBagLayout());
        qr.add(qrCodePanel);
        wifi.add(qr);
        endpointLabel.setHorizontalAlignment(JLabel.CENTER);
        wifi.add(endpointLabel, BorderLayout.SOUTH);
        instructions.add(wifi, CARD_QR);

        JPanel bluetooth = Karo.card(new BorderLayout(0, 12));
        bluetooth.add(new WrapLabel(Lang.text("Telefonda Bluetooth ile bağlan seçeneğini aç. Bilgisayarı seçip kodu gir veya QR kodunu tara.", "Choose Bluetooth on your phone. Select the computer and enter the code or scan the QR code."),
                Theme.FONT_BODY, Theme.TEXT_PRIMARY), BorderLayout.NORTH);
        JPanel btQr = Karo.panel(new GridBagLayout());
        btQr.add(btQrCodePanel);
        btQrSlotPanel.add(btQr, BT_QR_READY);
        btQrWaitTitleLabel.setHorizontalAlignment(JLabel.CENTER);
        btQrSlotPanel.add(btQrWaitTitleLabel, BT_QR_WAIT);
        bluetooth.add(btQrSlotPanel);
        JPanel btState = Karo.panel(new BorderLayout(8, 4));
        btState.add(btStatusDotLabel, BorderLayout.WEST);
        btState.add(btStatusTextLabel);
        btState.add(btQrCaptionLabel, BorderLayout.SOUTH);
        bluetooth.add(btState, BorderLayout.SOUTH);
        instructions.add(bluetooth, CARD_BT);
        return Karo.columns(left, instructions, .48, 744);
    }

    private JScrollPane buildDashboard() {
        ScrollablePanel body = new ScrollablePanel(new BorderLayout(0, 14));
        JPanel summary = Karo.card(new BorderLayout(0, 12));
        JPanel heading = Karo.panel(new BorderLayout(10, 0));
        JPanel identity = Karo.panel(new BorderLayout(0, 3));
        identity.add(Karo.label(Lang.text("KONTROL MERKEZİ", "CONTROL CENTER"), Theme.FONT_SMALL_BOLD, Theme.ACCENT), BorderLayout.NORTH);
        device.putClientProperty("html.disable", true);
        identity.add(device, BorderLayout.CENTER);
        heading.add(identity);
        heading.add(connection, BorderLayout.EAST);
        summary.add(heading, BorderLayout.NORTH);
        GridLayout metricGrid = new GridLayout(0, 4, 8, 7);
        JPanel indicators = new JPanel(metricGrid) {
            private void fit() {
                int width = getWidth();
                if (getParent() != null && getParent().getWidth() > 0) {
                    Insets insets = getParent().getInsets();
                    width = getParent().getWidth() - insets.left - insets.right;
                }
                metricGrid.setColumns(width == 0 || width >= Theme.scaled(640) ? 4 : 2);
            }
            @Override public Dimension getPreferredSize() {
                fit();
                return super.getPreferredSize();
            }
            @Override public void doLayout() {
                fit();
                super.doLayout();
            }
        };
        indicators.setOpaque(false);
        indicators.add(indicator(Lang.text("Bağlantı", "Connection"), connectionValue));
        indicators.add(indicator(Lang.text("Telefon pili", "Phone battery"), batteryValue));
        indicators.add(indicator(Lang.text("Gecikme", "Latency"), latencyValue));
        indicators.add(indicator(Lang.text("Dosya aktarımı", "File transfer"), transferValue));
        summary.add(indicators);
        body.add(summary, BorderLayout.NORTH);

        JPanel quick = Karo.card(new BorderLayout(0, 12));
        quick.add(Karo.label(Lang.text("Hızlı işlemler", "Quick actions"), Theme.FONT_SECTION, Theme.TEXT_PRIMARY), BorderLayout.NORTH);
        JPanel actions = Karo.panel(new GridLayout(0, 2, 8, 8));
        StyledButton choose = new StyledButton(Lang.text("Dosya seç", "Choose file"), Theme.ACCENT, Theme.ACCENT_HOVER, Theme.PILL_ACTIVE_FG);
        choose.setMinHeight(44);
        choose.setToolTipText(Lang.text("Dosyayı seç; göndermeden önce önizle", "Choose a file to preview before sending"));
        choose.addActionListener(e -> chooseFileAction.run());
        heroScreenBtn.setColors(Theme.BG_CARD_ALT, Theme.BORDER, Theme.TEXT_PRIMARY);
        heroScreenBtn.addActionListener(e -> openScreenAction.run());
        actions.add(choose);
        actions.add(heroScreenBtn);
        actions.add(shortcut(Lang.text("Panoyu gönder", "Send clipboard"), onSendDesktopClipboard));
        actions.add(shortcut(Lang.text("Panoyu aç", "Open clipboard"), openClipboardAction));
        actions.add(shortcut(Lang.text("Uzak fare", "Remote mouse"), openMouseAction));
        actions.add(shortcut(Lang.text("Oyun kolu", "Gamepad"), openGamepadAction));
        quick.add(actions);

        JPanel footer = Karo.panel(new BorderLayout(6, 6));
        screenHint.setVisible(false);
        footer.add(screenHint, BorderLayout.NORTH);
        JPanel footerActions = Karo.panel(new FlowLayout(FlowLayout.LEFT, 6, 0));
        StyledButton files = new StyledButton(Lang.text("Dosya geçmişi", "File history"), Theme.BG_INPUT, Theme.BORDER, Theme.TEXT_SECONDARY);
        files.addActionListener(e -> openFilesAction.run());
        footerActions.add(files);
        StyledButton disconnect = new StyledButton(Lang.text("Bağlantıyı kes", "Disconnect"), Theme.BG_INPUT, Theme.DANGER_HOVER, Theme.DANGER);
        disconnect.addActionListener(e -> onDisconnect.run());
        footerActions.add(disconnect);
        footer.add(footerActions);
        quick.add(footer, BorderLayout.SOUTH);

        mediaCard = buildHeroMediaCard();
        JPanel left = Karo.stack(quick, buildLastClipCard());
        JPanel right = Karo.stack(mediaCard, Karo.stack(buildNotificationsCard(), null));
        body.add(Karo.columnsBody(left, right, .52, 760));
        return Karo.scroll(body);
    }

    private JPanel indicator(String title, JLabel value) {
        JPanel chip = new RoundedPanel(12, Theme.BG_INPUT, Theme.BORDER, new BorderLayout(0, 3));
        chip.setBorder(new EmptyBorder(8, 12, 8, 12));
        chip.add(Karo.label(title, Theme.FONT_SMALL, Theme.TEXT_MUTED), BorderLayout.NORTH);
        chip.add(value);
        return chip;
    }

    private StyledButton shortcut(String title, Runnable action) {
        StyledButton button = new StyledButton(title, Theme.BG_CARD_ALT, Theme.BORDER, Theme.TEXT_PRIMARY);
        button.addActionListener(e -> action.run());
        button.setMinHeight(46);
        return button;
    }

    private HeroMediaCard buildHeroMediaCard() {
        HeroMediaCard card = new HeroMediaCard();
        card.setLayout(new BorderLayout(0, 12));
        card.setBorder(new EmptyBorder(16, 18, 16, 18));

        JPanel topRow = new JPanel(new BorderLayout(16, 0));
        topRow.setOpaque(false);

        albumArtView = new AlbumArtView(86);
        JPanel artWrap = new JPanel(new BorderLayout());
        artWrap.setOpaque(false);
        artWrap.add(albumArtView, BorderLayout.CENTER);

        JPanel infoCol = new JPanel();
        infoCol.setOpaque(false);
        infoCol.setLayout(new BoxLayout(infoCol, BoxLayout.Y_AXIS));
        infoCol.setMinimumSize(new Dimension(0, 0));

        JPanel badgeRow = new JPanel(new BorderLayout(5, 0)) {
            @Override
            public Dimension getMaximumSize() {
                return new Dimension(Integer.MAX_VALUE, getPreferredSize().height);
            }
        };
        badgeRow.setOpaque(false);
        badgeRow.setAlignmentX(Component.LEFT_ALIGNMENT);
        badgeRow.setMinimumSize(new Dimension(0, 0));
        mediaBadgeDot = new JLabel("●");
        mediaBadgeDot.setFont(Theme.FONT_SMALL);
        mediaBadgeDot.setForeground(Theme.TEXT_MUTED);
        mediaPlayerLabel = new JLabel(Lang.text("Telefon medyası", "Phone media"));
        mediaPlayerLabel.putClientProperty("html.disable", Boolean.TRUE);
        mediaPlayerLabel.setFont(Theme.FONT_SMALL);
        mediaPlayerLabel.setForeground(Theme.TEXT_SECONDARY);
        mediaPlayerLabel.setMinimumSize(new Dimension(0, 0));
        badgeRow.add(mediaBadgeDot, BorderLayout.WEST);
        badgeRow.add(mediaPlayerLabel, BorderLayout.CENTER);

        mediaTitleLabel = new JLabel(Lang.text("Medya oynatılmıyor", "Nothing playing"));
        mediaTitleLabel.putClientProperty("html.disable", Boolean.TRUE);
        mediaTitleLabel.setFont(Theme.FONT_TITLE);
        mediaTitleLabel.setForeground(Theme.TEXT_PRIMARY);
        mediaTitleLabel.setAlignmentX(Component.LEFT_ALIGNMENT);
        mediaTitleLabel.setMinimumSize(new Dimension(0, 0));
        mediaTitleLabel.setToolTipText(Lang.text("Medya oynatılmıyor", "Nothing playing"));

        mediaSubtitleLabel = new JLabel(Lang.text("Telefonda müzik veya video başlat.", "Start music or video on your phone."));
        mediaSubtitleLabel.putClientProperty("html.disable", Boolean.TRUE);
        mediaSubtitleLabel.setFont(Theme.FONT_SMALL);
        mediaSubtitleLabel.setForeground(Theme.TEXT_SECONDARY);
        mediaSubtitleLabel.setAlignmentX(Component.LEFT_ALIGNMENT);
        mediaSubtitleLabel.setMinimumSize(new Dimension(0, 0));
        mediaSubtitleLabel.setToolTipText(Lang.text("Telefonda müzik veya video başlat.", "Start music or video on your phone."));

        infoCol.add(Box.createVerticalGlue());
        infoCol.add(badgeRow);
        infoCol.add(Box.createVerticalStrut(5));
        infoCol.add(mediaTitleLabel);
        infoCol.add(Box.createVerticalStrut(3));
        infoCol.add(mediaSubtitleLabel);
        infoCol.add(Box.createVerticalGlue());

        topRow.add(artWrap, BorderLayout.WEST);
        topRow.add(infoCol, BorderLayout.CENTER);

        JPanel bottomStack = new JPanel();
        bottomStack.setOpaque(false);
        bottomStack.setLayout(new BoxLayout(bottomStack, BoxLayout.Y_AXIS));

        mediaSeekRow = new JPanel(new BorderLayout(8, 0));
        mediaSeekRow.setOpaque(false);
        mediaSeekRow.setAlignmentX(Component.LEFT_ALIGNMENT);
        mediaSeekRow.setVisible(false);

        mediaPosLabel = new JLabel("0:00");
        mediaPosLabel.setFont(Theme.FONT_SMALL);
        mediaPosLabel.setForeground(Theme.TEXT_MUTED);

        mediaDurLabel = new JLabel("0:00");
        mediaDurLabel.setFont(Theme.FONT_SMALL);
        mediaDurLabel.setForeground(Theme.TEXT_MUTED);

        mediaSeekBar = new MediaSeekBar(fraction -> {
            if (mediaDurationMs > 0) {
                long target = (long) (mediaDurationMs * fraction);
                mediaPositionMs = target;
                mediaLastSyncWallMs = System.currentTimeMillis();
                updateSeekVisuals(target, mediaDurationMs);
                onMediaCommand.accept("SEEK:" + target);
            }
        });

        mediaSeekRow.add(mediaPosLabel, BorderLayout.WEST);
        mediaSeekRow.add(mediaSeekBar, BorderLayout.CENTER);
        mediaSeekRow.add(mediaDurLabel, BorderLayout.EAST);

        mediaControlsPanel = new JPanel(new FlowLayout(FlowLayout.CENTER, 12, 0));
        mediaControlsPanel.setOpaque(false);
        mediaControlsPanel.setAlignmentX(Component.LEFT_ALIGNMENT);
        mediaControlsPanel.setBorder(new EmptyBorder(6, 0, 0, 0));
        mediaControlsPanel.setVisible(false);

        CircleMediaButton prevBtn = new CircleMediaButton(CircleMediaButton.Kind.PREV, false, 34);
        prevBtn.setToolTipText(Lang.text("Önceki parça", "Previous track"));
        prevBtn.addActionListener(e -> onMediaCommand.accept("PREVIOUS"));

        mediaPlayPauseBtn = new CircleMediaButton(CircleMediaButton.Kind.PLAY, true, 42);
        mediaPlayPauseBtn.setToolTipText(Lang.text("Oynat / Duraklat", "Play / pause"));
        mediaPlayPauseBtn.addActionListener(e -> onMediaCommand.accept("PLAY_PAUSE"));

        CircleMediaButton nextBtn = new CircleMediaButton(CircleMediaButton.Kind.NEXT, false, 34);
        nextBtn.setToolTipText(Lang.text("Sonraki parça", "Next track"));
        nextBtn.addActionListener(e -> onMediaCommand.accept("NEXT"));

        mediaControlsPanel.add(prevBtn);
        mediaControlsPanel.add(mediaPlayPauseBtn);
        mediaControlsPanel.add(nextBtn);

        bottomStack.add(mediaSeekRow);
        bottomStack.add(mediaControlsPanel);

        card.add(topRow, BorderLayout.CENTER);
        card.add(bottomStack, BorderLayout.SOUTH);
        return card;
    }

    private RoundedPanel buildLastClipCard() {
        RoundedPanel card = new RoundedPanel(18, Theme.BG_CARD, Theme.BORDER, new BorderLayout(0, 10));
        card.setBorder(new EmptyBorder(14, 16, 14, 16));

        JPanel top = new JPanel(new BorderLayout(8, 0));
        top.setOpaque(false);

        JPanel titleMeta = new JPanel(new WrapLayout(FlowLayout.LEFT, 8, 2));
        titleMeta.setOpaque(false);
        titleMeta.setMinimumSize(new Dimension(0, 0));

        JLabel title = new JLabel(Lang.text("Son Pano", "Latest clipboard"));
        title.setFont(Theme.FONT_BODY_BOLD);
        title.setForeground(Theme.TEXT_PRIMARY);

        lastClipSourceBadge = new RoundedPanel(8, Theme.PHONE_BADGE_BG, null, new FlowLayout(FlowLayout.CENTER, 7, 1));
        lastClipSourceLabel = new JLabel(Lang.text("Boş", "Empty"));
        lastClipSourceLabel.setFont(Theme.FONT_SMALL);
        lastClipSourceLabel.setForeground(Theme.PHONE_BADGE_FG);
        lastClipSourceBadge.add(lastClipSourceLabel);
        lastClipSourceBadge.setVisible(false);

        lastClipTimeLabel = new JLabel("");
        lastClipTimeLabel.setFont(Theme.FONT_SMALL);
        lastClipTimeLabel.setForeground(Theme.TEXT_MUTED);

        titleMeta.add(title);
        titleMeta.add(lastClipSourceBadge);
        titleMeta.add(lastClipTimeLabel);

        JPanel btns = new JPanel(new FlowLayout(FlowLayout.RIGHT, 6, 0));
        btns.setOpaque(false);

        lastClipCopyBtn = new StyledButton(Lang.text("Kopyala", "Copy"), Theme.BG_INPUT, Theme.BG_CARD_ALT, Theme.ACCENT, 8, Theme.FONT_SMALL, Theme.BORDER);
        lastClipCopyBtn.setMinHeight(24);
        lastClipCopyBtn.setMargin(new Insets(3, 10, 3, 10));
        lastClipCopyBtn.addActionListener(e -> {
            if (latestClipboardItem != null) {
                onCopyText.accept(latestClipboardItem.content());
            }
        });
        lastClipCopyBtn.setVisible(false);

        StyledButton openAllBtn = new StyledButton(Lang.text("Geçmiş", "History"), Theme.BG_CARD_ALT, Theme.BORDER, Theme.TEXT_SECONDARY, 8, Theme.FONT_SMALL, Theme.BORDER);
        openAllBtn.setMinHeight(24);
        openAllBtn.setMargin(new Insets(3, 10, 3, 10));
        openAllBtn.addActionListener(e -> openClipboardAction.run());

        btns.add(lastClipCopyBtn);
        btns.add(openAllBtn);

        top.add(titleMeta, BorderLayout.CENTER);
        top.add(btns, BorderLayout.EAST);

        RoundedPanel bodyBox = new RoundedPanel(12, Theme.BG_INPUT, Theme.BORDER_SUBTLE, new BorderLayout());
        bodyBox.setBorder(new EmptyBorder(10, 12, 10, 12));
        bodyBox.setCursor(Cursor.getPredefinedCursor(Cursor.HAND_CURSOR));
        bodyBox.setToolTipText(Lang.text("Kopyalamak için tıklayın", "Click to copy"));
        MouseAdapter copyBodyClick = new MouseAdapter() {
            @Override
            public void mouseClicked(MouseEvent e) {
                if (latestClipboardItem != null) {
                    onCopyText.accept(latestClipboardItem.content());
                }
            }

            @Override
            public void mouseEntered(MouseEvent e) {
                if (latestClipboardItem != null) {
                    bodyBox.setBorderColor(Theme.ACCENT);
                }
            }

            @Override
            public void mouseExited(MouseEvent e) {
                bodyBox.setBorderColor(Theme.BORDER_SUBTLE);
            }
        };
        bodyBox.addMouseListener(copyBodyClick);

        lastClipBodyLabel = new JLabel(Lang.text("Henüz senkronize edilen pano metni yok.", "No synced clipboard text yet."));
        lastClipBodyLabel.putClientProperty("html.disable", Boolean.TRUE);
        lastClipBodyLabel.setFont(Theme.FONT_BODY);
        lastClipBodyLabel.setForeground(Theme.TEXT_SECONDARY);
        lastClipBodyLabel.setMinimumSize(new Dimension(0, 0));
        lastClipBodyLabel.addMouseListener(copyBodyClick);
        bodyBox.add(lastClipBodyLabel, BorderLayout.CENTER);

        card.add(top, BorderLayout.NORTH);
        card.add(bodyBox, BorderLayout.CENTER);
        return card;
    }

    private RoundedPanel buildNotificationsCard() {
        RoundedPanel notifsCard = new RoundedPanel(18, Theme.BG_CARD, Theme.BORDER, new BorderLayout(0, 10));
        notifsCard.setBorder(new EmptyBorder(14, 16, 14, 16));

        JPanel notifsTop = new JPanel(new BorderLayout(8, 0));
        notifsTop.setOpaque(false);
        recentNotifsTitle = new JLabel(Lang.text("Son bildirimler", "Recent notifications"));
        recentNotifsTitle.setFont(Theme.FONT_BODY_BOLD);
        recentNotifsTitle.setForeground(Theme.TEXT_PRIMARY);
        recentNotifsTitle.setMinimumSize(new Dimension(0, 0));
        StyledButton viewAllBtn = new StyledButton(Lang.text("Tümü", "All"), Theme.BG_CARD_ALT, Theme.BORDER, Theme.ACCENT, 8, Theme.FONT_SMALL, Theme.BORDER);
        viewAllBtn.setMinHeight(24);
        viewAllBtn.setMargin(new Insets(3, 10, 3, 10));
        viewAllBtn.addActionListener(e -> openNotificationsAction.run());
        notifsTop.add(recentNotifsTitle, BorderLayout.CENTER);
        notifsTop.add(viewAllBtn, BorderLayout.EAST);

        recentNotifsList = new JPanel();
        recentNotifsList.setOpaque(false);
        recentNotifsList.setLayout(new BoxLayout(recentNotifsList, BoxLayout.Y_AXIS));

        notifsCard.add(notifsTop, BorderLayout.NORTH);
        notifsCard.add(recentNotifsList, BorderLayout.CENTER);
        return notifsCard;
    }

    public void updateBluetoothStatus(boolean available, String statusText) {
        updateBluetoothStatus(available, statusText, this.lastBtAddress);
    }

    public void updateBluetoothStatus(boolean available, String statusText, String btAddress) {
        this.lastBtAvailable = available;
        this.lastBtStatusText = statusText == null ? "" : statusText;
        this.lastBtAddress = btAddress == null ? "" : btAddress.trim().toUpperCase(Locale.ROOT);

        if (btStatusDotLabel != null && btStatusTextLabel != null) {
            boolean poweredOff = (lastBtStatusText.toLowerCase(Locale.ROOT).contains("kapalı") || lastBtStatusText.startsWith("Bluetooth is off"));
            btStatusDotLabel.setForeground(available ? (poweredOff ? Theme.WARNING : Theme.SUCCESS) : Theme.DANGER);
            btStatusTextLabel.setText(lastBtStatusText.isBlank() ? Lang.text("Bluetooth durumu bilinmiyor", "Bluetooth status unknown") : lastBtStatusText);
        }
        refreshBluetoothQrView();
    }

    private void refreshBluetoothQrView() {
        if (btQrCards == null || btQrSlotPanel == null || btQrCodePanel == null) {
            return;
        }
        boolean poweredOff = (lastBtStatusText.toLowerCase(Locale.ROOT).contains("kapalı") || lastBtStatusText.startsWith("Bluetooth is off"));
        if (lastBtAvailable && !poweredOff && lastPayload != null) {
            btQrCodePanel.setSeed(lastPayload.toBluetoothQrUri(lastBtAddress));
            btQrCards.show(btQrSlotPanel, BT_QR_READY);
            if (btQrCaptionLabel != null) {
                btQrCaptionLabel.setText(lastBtAddress.isEmpty()
                        ? Lang.text("Bluetooth QR Kodu", "Bluetooth QR code")
                        : "BT MAC: " + lastBtAddress);
            }
        } else {
            btQrCards.show(btQrSlotPanel, BT_QR_WAIT);
            if (btQrWaitTitleLabel != null) {
                btQrWaitTitleLabel.setText(poweredOff
                        ? Lang.text("<html><div style='text-align:center;'>Bluetooth kapalı<br>Açınca QR hazır olur</div></html>", "<html><div style='text-align:center;'>Bluetooth is off<br>Turn it on to show the QR code</div></html>")
                        : Lang.text("<html><div style='text-align:center;'>Bluetooth adaptörü<br>bekleniyor</div></html>", "<html><div style='text-align:center;'>Waiting for the<br>Bluetooth adapter</div></html>"));
            }
            if (btQrCaptionLabel != null) {
                btQrCaptionLabel.setText(Lang.text("Bluetooth QR Kodu", "Bluetooth QR code"));
            }
        }
    }

    public void renderConnectionState(ConnectionState state) {
        renderConnectionState(state, "");
    }

    public void renderConnectionState(ConnectionState state, String listenError) {
        tiles.updateConnection(state);
        PairingPayload payload = state.pairingPayload();
        lastPayload = payload;
        currentPairingCode = payload.pairingCode();
        pairingCodeLabel.setText(currentPairingCode);
        String address = payload.host() + ":" + payload.port() + "  ·  " + payload.deviceName();
        endpointLabel.setText(address);
        endpointLabel.setToolTipText(address);
        qrCodePanel.setSeed(payload.toQrUri());
        refreshBluetoothQrView();
        boolean bt = state.mode() == ConnectionMode.BLUETOOTH;
        modeSwitcher.setSelectedIndex(bt ? 1 : 0, false);
        modeSwitcher.setVisible(!state.connected());
        ((CardLayout) instructions.getLayout()).show(instructions, bt ? CARD_BT : CARD_QR);
        modeCards.show(modePanel, state.connected() ? CARD_CONNECTED : CARD_QR);
        boolean error = !state.connected() && listenError != null && !listenError.isBlank();
        status.setText(error ? listenError : "");
        status.setForeground(Theme.DANGER);
        status.setToolTipText(error ? listenError : null);
        if (state.connected()) {
            String name = state.connectedDeviceName();
            device.setText(name == null || name.isBlank() ? Lang.text("Telefon", "Phone") : name);
            device.setToolTipText(device.getText());
            connectionValue.setText(bt ? "Bluetooth" : "Wi-Fi");
            heroScreenBtn.setEnabled(!bt);
            heroScreenBtn.setToolTipText(bt ? Lang.text("Yansıtma için Wi-Fi bağlantısı gerekli", "Wi-Fi required for mirroring") : null);
            screenHint.setVisible(bt);
        } else {
            updatePhoneMedia(false, false, "", "", "", "", 0L, 0L, "", false);
        }
    }

    public void updatePhoneMedia(
            boolean active,
            boolean playing,
            String title,
            String artist,
            String album,
            String player,
            long durationMs,
            long positionMs,
            String artB64,
            boolean artKeep
    ) {
        if (mediaTitleLabel == null) {
            return;
        }
        this.mediaActive = active;
        this.mediaPlaying = playing;
        this.mediaDurationMs = Math.max(0L, durationMs);
        this.mediaPositionMs = Math.max(0L, positionMs);
        this.mediaLastSyncWallMs = System.currentTimeMillis();

        if (!active) {
            mediaTickTimer.stop();
            mediaBadgeDot.setForeground(Theme.TEXT_MUTED);
            mediaPlayerLabel.setText(Lang.text("Telefon medyası", "Phone media"));
            mediaTitleLabel.setText(Lang.text("Medya oynatılmıyor", "Nothing playing"));
            mediaSubtitleLabel.setText(Lang.text("Telefonda müzik veya video başlat.", "Start music or video on your phone."));
            mediaSeekRow.setVisible(false);
            mediaControlsPanel.setVisible(false);
            tiles.updateTrack("", "", false, null);
            albumArtView.setArtwork(null);
            mediaCard.setAccentTint(null);
            return;
        }

        if (!artKeep) {
            BufferedImage artImg = decodeArtImage(artB64);
            albumArtView.setArtwork(artImg);
            mediaCard.setAccentTint(artImg != null ? extractSoftAccent(artImg) : Theme.ACCENT);
        }

        String safePlayer = (player == null || player.isBlank()) ? Lang.text("Telefon", "Phone") : player.trim();
        mediaBadgeDot.setForeground(playing ? Theme.SUCCESS : Theme.WARNING);
        mediaPlayerLabel.setText(safePlayer + "  ·  " + (playing ? Lang.text("Çalıyor", "Playing") : Lang.text("Duraklatıldı", "Paused")));
        String cleanTitle = (title == null || title.isBlank()) ? Lang.text("Medya oynatılıyor", "Playing media") : title.trim();
        mediaTitleLabel.setText(truncate(cleanTitle, 56));
        mediaTitleLabel.setToolTipText(cleanTitle);

        StringBuilder sub = new StringBuilder();
        if (artist != null && !artist.isBlank()) {
            sub.append(artist.trim());
        }
        if (album != null && !album.isBlank() && !album.equalsIgnoreCase(title)) {
            if (!sub.isEmpty()) {
                sub.append("  ·  ");
            }
            sub.append(album.trim());
        }
        String subFull = sub.isEmpty() ? safePlayer : sub.toString();
        tiles.updateTrack(cleanTitle, subFull, playing, albumArtView.artwork);
        mediaSubtitleLabel.setText(truncate(subFull, 68));
        mediaSubtitleLabel.setToolTipText(subFull);

        mediaPlayPauseBtn.setKind(playing ? CircleMediaButton.Kind.PAUSE : CircleMediaButton.Kind.PLAY);
        mediaControlsPanel.setVisible(true);

        if (mediaDurationMs > 0) {
            mediaSeekRow.setVisible(true);
            updateSeekVisuals(mediaPositionMs, mediaDurationMs);
        } else {
            mediaSeekRow.setVisible(false);
        }

        if (playing && mediaDurationMs > 0) {
            if (!mediaTickTimer.isRunning()) {
                mediaTickTimer.start();
            }
        } else {
            mediaTickTimer.stop();
        }
    }

    private void tickMediaProgress() {
        if (!mediaActive || !mediaPlaying || mediaDurationMs <= 0) {
            mediaTickTimer.stop();
            return;
        }
        long elapsed = System.currentTimeMillis() - mediaLastSyncWallMs;
        long est = Math.min(mediaDurationMs, mediaPositionMs + Math.max(0L, elapsed));
        updateSeekVisuals(est, mediaDurationMs);
    }

    private void updateSeekVisuals(long posMs, long durMs) {
        long clamped = Math.max(0L, Math.min(durMs, posMs));
        mediaPosLabel.setText(formatDuration(clamped));
        mediaDurLabel.setText(formatDuration(durMs));
        float frac = durMs <= 0 ? 0f : (float) clamped / (float) durMs;
        mediaSeekBar.setProgress(frac);
    }

    public void updatePhoneNotifications(List<NotificationItem> allItems) {
        if (recentNotifsList == null) {
            return;
        }
        recentNotifsList.removeAll();
        int shown = 0;
        if (allItems != null) {
            for (NotificationItem item : allItems) {
                if (item.source() != NotificationItem.Source.PHONE) {
                    continue;
                }
                boolean isCall = "CALL_RINGING".equals(item.kind()) || "CALL_MISSED".equals(item.kind());
                Color stripeColor = isCall ? Theme.SUCCESS : Theme.ACCENT;

                RoundedPanel row = new RoundedPanel(12, Theme.BG_INPUT, Theme.BORDER, new BorderLayout(10, 0));
                row.putClientProperty("html.disable", Boolean.TRUE);
                row.setBorder(new EmptyBorder(8, 10, 8, 12));
                row.setAlignmentX(Component.LEFT_ALIGNMENT);
                row.setCursor(Cursor.getPredefinedCursor(Cursor.HAND_CURSOR));
                row.setMinimumSize(new Dimension(0, 0));

                JPanel stripe = new JPanel();
                stripe.setBackground(stripeColor);
                stripe.setPreferredSize(new Dimension(3, 30));

                JPanel textBox = new JPanel();
                textBox.setOpaque(false);
                textBox.setLayout(new BoxLayout(textBox, BoxLayout.Y_AXIS));
                textBox.setMinimumSize(new Dimension(0, 0));

                String appTag = (item.app() == null || item.app().isBlank()) ? Lang.text("Telefon", "Phone") : item.app();
                JLabel meta = new JLabel(appTag + " · " + item.formattedTime());
                meta.putClientProperty("html.disable", Boolean.TRUE);
                meta.setFont(Theme.FONT_SMALL);
                meta.setForeground(stripeColor);
                meta.setMinimumSize(new Dimension(0, 0));

                String titleText = item.title() == null ? "" : item.title();
                String bodyText = item.body() == null ? "" : item.body();
                String line = (!bodyText.isBlank() && !bodyText.equals(titleText))
                        ? (titleText + " — " + bodyText)
                        : titleText;
                String cleanLine = line.replace('\r', ' ').replace('\n', ' ').trim();
                JLabel content = new JLabel(truncate(cleanLine, 90));
                content.putClientProperty("html.disable", Boolean.TRUE);
                content.setFont(Theme.FONT_BODY);
                content.setForeground(Theme.TEXT_PRIMARY);
                content.setMinimumSize(new Dimension(0, 0));
                content.setToolTipText(cleanLine);
                row.setToolTipText(Lang.text("Bildirim detayını aç", "Open notification details"));

                textBox.add(meta);
                textBox.add(Box.createVerticalStrut(2));
                textBox.add(content);

                row.add(stripe, BorderLayout.WEST);
                row.add(textBox, BorderLayout.CENTER);

                NotificationDetails.bind(row, () -> NotificationDetails.show(row, item, onCopyText));
                row.addMouseListener(new MouseAdapter() {
                    @Override
                    public void mouseEntered(MouseEvent e) {
                        row.setBorderColor(Theme.ACCENT);
                    }

                    @Override
                    public void mouseExited(MouseEvent e) {
                        row.setBorderColor(Theme.BORDER);
                    }
                });

                recentNotifsList.add(row);
                recentNotifsList.add(Box.createVerticalStrut(6));
                shown++;
                if (shown >= 3) {
                    break;
                }
            }
        }
        if (shown == 0) {
            JLabel empty = new JLabel(Lang.text("Telefondan henüz bildirim gelmedi.", "No phone notifications yet."));
            empty.setFont(Theme.FONT_SMALL);
            empty.setForeground(Theme.TEXT_SECONDARY);
            empty.setAlignmentX(Component.LEFT_ALIGNMENT);
            recentNotifsList.add(empty);
        }
        recentNotifsList.revalidate();
        recentNotifsList.repaint();
    }

    public void updateLatestItem(ClipboardItem item) {
        this.latestClipboardItem = item;
        if (item == null) {
            if (lastClipSourceBadge != null) {
                lastClipSourceBadge.setVisible(false);
            }
            if (lastClipTimeLabel != null) {
                lastClipTimeLabel.setText("");
            }
            if (lastClipBodyLabel != null) {
                lastClipBodyLabel.setText(Lang.text("Henüz senkronize edilen pano metni yok.", "No synced clipboard text yet."));
                lastClipBodyLabel.setForeground(Theme.TEXT_MUTED);
            }
            if (lastClipCopyBtn != null) {
                lastClipCopyBtn.setVisible(false);
            }
            return;
        }
        String text = item.content().replace('\r', ' ').replace('\n', ' ').trim();

        if (lastClipSourceBadge != null && lastClipSourceLabel != null) {
            boolean isDesktop = item.source() == ClipboardItem.Source.DESKTOP;
            lastClipSourceBadge.setBackground(isDesktop ? Theme.DESKTOP_BADGE_BG : Theme.PHONE_BADGE_BG);
            lastClipSourceLabel.setForeground(isDesktop ? Theme.DESKTOP_BADGE_FG : Theme.PHONE_BADGE_FG);
            lastClipSourceLabel.setText(Lang.text(item.source().getLabel(), item.source().name().equals("PHONE") ? "Phone" : "Desktop"));
            lastClipSourceBadge.setVisible(true);
        }
        if (lastClipTimeLabel != null) {
            lastClipTimeLabel.setText(item.formattedTime());
        }
        if (lastClipBodyLabel != null) {
            lastClipBodyLabel.setText(truncate(text, 120));
            lastClipBodyLabel.setToolTipText(item.content());
            lastClipBodyLabel.setForeground(Theme.TEXT_PRIMARY);
        }
        if (lastClipCopyBtn != null) {
            lastClipCopyBtn.setVisible(true);
        }
    }

    private static BufferedImage decodeArtImage(String b64) {
        if (b64 == null || b64.isBlank()) {
            return null;
        }
        try {
            byte[] bytes = Base64.getDecoder().decode(b64);
            return ImageIO.read(new ByteArrayInputStream(bytes));
        } catch (Exception ignored) {
            return null;
        }
    }

    private static Color extractSoftAccent(BufferedImage img) {
        long rSum = 0, gSum = 0, bSum = 0, count = 0;
        int w = img.getWidth();
        int h = img.getHeight();
        for (int y = 0; y < h; y += 4) {
            for (int x = 0; x < w; x += 4) {
                int rgb = img.getRGB(x, y);
                int r = (rgb >> 16) & 0xFF;
                int g = (rgb >> 8) & 0xFF;
                int b = rgb & 0xFF;
                if (r + g + b > 70) {
                    rSum += r;
                    gSum += g;
                    bSum += b;
                    count++;
                }
            }
        }
        if (count == 0) {
            return Theme.ACCENT;
        }
        return new Color((int) (rSum / count), (int) (gSum / count), (int) (bSum / count));
    }

    private static String formatDuration(long ms) {
        long totalSec = Math.max(0L, ms / 1000L);
        long min = totalSec / 60L;
        long sec = totalSec % 60L;
        return String.format("%d:%02d", min, sec);
    }

    private static String truncate(String s, int max) {
        if (s == null) {
            return "";
        }
        return s.length() > max ? s.substring(0, max - 1) + "…" : s;
    }

    private static final class HeroMediaCard extends JPanel {
        private Color accentTint = null;

        HeroMediaCard() {
            setOpaque(false);
        }

        void setAccentTint(Color color) {
            this.accentTint = color;
            repaint();
        }

        @Override
        protected void paintComponent(Graphics g) {
            Graphics2D g2 = (Graphics2D) g.create();
            g2.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
            int w = getWidth();
            int h = getHeight();
            RoundRectangle2D.Float shape = new RoundRectangle2D.Float(0.5f, 0.5f, w - 1f, h - 1f, 44f, 44f);
            g2.setColor(Theme.BG_CARD);
            g2.fill(shape);
            if (accentTint != null) {
                Color glow = new Color(accentTint.getRed(), accentTint.getGreen(), accentTint.getBlue(), 42);
                Color transparent = new Color(accentTint.getRed(), accentTint.getGreen(), accentTint.getBlue(), 0);
                g2.setPaint(new GradientPaint(0, 0, glow, w * 0.58f, h, transparent));
                g2.fill(shape);
            }
            g2.setColor(Theme.BORDER);
            g2.setStroke(new BasicStroke(1f));
            g2.draw(shape);
            g2.dispose();
        }
    }

    private static final class AlbumArtView extends JComponent {
        private final int size;
        private BufferedImage artwork;

        AlbumArtView(int size) {
            this.size = size;
            setPreferredSize(new Dimension(size, size));
            setMinimumSize(new Dimension(size, size));
            setMaximumSize(new Dimension(size, size));
            setOpaque(false);
        }

        void setArtwork(BufferedImage img) {
            this.artwork = img;
            repaint();
        }

        @Override
        protected void paintComponent(Graphics g) {
            Graphics2D g2 = (Graphics2D) g.create();
            g2.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
            g2.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BICUBIC);
            int yOff = Math.max(0, (getHeight() - size) / 2);
            RoundRectangle2D.Float clip = new RoundRectangle2D.Float(0, yOff, size, size, 16, 16);
            if (artwork != null) {
                g2.setClip(clip);
                g2.drawImage(artwork, 0, yOff, size, size, null);
                g2.setClip(null);
            } else {
                Karo.paintArt(g2, "media", 0, yOff, size, size);
            }
            g2.setColor(new Color(255, 255, 255, 26));
            g2.setStroke(new BasicStroke(1f));
            g2.draw(new RoundRectangle2D.Float(0.5f, yOff + 0.5f, size - 1f, size - 1f, 16, 16));
            g2.dispose();
        }
    }

    private static final class MediaSeekBar extends JComponent {
        private float progress = 0f;
        private boolean hovered = false;

        MediaSeekBar(Consumer<Float> onSeek) {
            setPreferredSize(new Dimension(120, 18));
            setCursor(Cursor.getPredefinedCursor(Cursor.HAND_CURSOR));
            setOpaque(false);
            MouseAdapter adapter = new MouseAdapter() {
                @Override
                public void mouseClicked(MouseEvent e) {
                    if (getWidth() > 0) {
                        float f = Math.max(0f, Math.min(1f, (float) e.getX() / (float) getWidth()));
                        onSeek.accept(f);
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
            };
            addMouseListener(adapter);
        }

        void setProgress(float fraction) {
            this.progress = Math.max(0f, Math.min(1f, fraction));
            repaint();
        }

        @Override
        protected void paintComponent(Graphics g) {
            Graphics2D g2 = (Graphics2D) g.create();
            g2.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
            int w = getWidth();
            int h = getHeight();
            int trackH = hovered ? 6 : 4;
            int ty = (h - trackH) / 2;

            g2.setColor(new Color(255, 255, 255, 28));
            g2.fillRoundRect(0, ty, w, trackH, trackH, trackH);

            int fillW = Math.max(trackH, Math.round(w * progress));
            if (progress <= 0.001f) {
                fillW = 0;
            }
            if (fillW > 0) {
                g2.setColor(Theme.ACCENT);
                g2.fillRoundRect(0, ty, Math.min(w, fillW), trackH, trackH, trackH);
            }
            if (hovered && w > 8) {
                int kx = Math.max(5, Math.min(w - 5, Math.round(w * progress)));
                g2.setColor(Color.WHITE);
                g2.fillOval(kx - 5, h / 2 - 5, 10, 10);
            }
            g2.dispose();
        }
    }

    private static final class CircleMediaButton extends JButton {
        enum Kind {
            PREV, PLAY, PAUSE, NEXT
        }

        private Kind kind;
        private final boolean primary;
        private boolean hovered = false;

        CircleMediaButton(Kind kind, boolean primary, int size) {
            this.kind = kind;
            this.primary = primary;
            setPreferredSize(new Dimension(size, size));
            setMinimumSize(new Dimension(size, size));
            setMaximumSize(new Dimension(size, size));
            setOpaque(false);
            setContentAreaFilled(false);
            setBorderPainted(false);
            setFocusPainted(false);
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

        void setKind(Kind newKind) {
            this.kind = newKind;
            repaint();
        }

        @Override
        protected void paintComponent(Graphics g) {
            Graphics2D g2 = (Graphics2D) g.create();
            g2.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
            int w = getWidth();
            int h = getHeight();
            Color bg = primary
                    ? (hovered ? Theme.ACCENT_HOVER : Theme.ACCENT)
                    : (hovered ? Theme.BG_CARD_ALT : Theme.BG_INPUT);
            g2.setColor(bg);
            g2.fill(new Ellipse2D.Float(1, 1, w - 2, h - 2));
            if (!primary) {
                g2.setColor(Theme.BORDER);
                g2.draw(new Ellipse2D.Float(1, 1, w - 2, h - 2));
            }
            g2.setColor(primary ? Theme.PILL_ACTIVE_FG : Theme.TEXT_PRIMARY);
            int cx = w / 2;
            int cy = h / 2;
            switch (kind) {
                case PLAY -> {
                    Path2D tri = new Path2D.Float();
                    tri.moveTo(cx - 4, cy - 7);
                    tri.lineTo(cx + 7, cy);
                    tri.lineTo(cx - 4, cy + 7);
                    tri.closePath();
                    g2.fill(tri);
                }
                case PAUSE -> {
                    g2.fillRoundRect(cx - 5, cy - 7, 3, 14, 2, 2);
                    g2.fillRoundRect(cx + 2, cy - 7, 3, 14, 2, 2);
                }
                case PREV -> {
                    g2.fillRoundRect(cx - 6, cy - 5, 2, 10, 1, 1);
                    Path2D tri = new Path2D.Float();
                    tri.moveTo(cx + 5, cy - 5);
                    tri.lineTo(cx - 3, cy);
                    tri.lineTo(cx + 5, cy + 5);
                    tri.closePath();
                    g2.fill(tri);
                }
                case NEXT -> {
                    g2.fillRoundRect(cx + 4, cy - 5, 2, 10, 1, 1);
                    Path2D tri = new Path2D.Float();
                    tri.moveTo(cx - 5, cy - 5);
                    tri.lineTo(cx + 3, cy);
                    tri.lineTo(cx - 5, cy + 5);
                    tri.closePath();
                    g2.fill(tri);
                }
            }
            g2.dispose();
        }
    }
}
