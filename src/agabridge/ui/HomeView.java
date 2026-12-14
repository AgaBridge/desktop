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
import java.awt.GridBagConstraints;
import java.awt.GridBagLayout;
import java.awt.GridLayout;
import java.awt.Insets;
import java.awt.RenderingHints;
import java.awt.event.ComponentAdapter;
import java.awt.event.ComponentEvent;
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
import javax.swing.BorderFactory;
import javax.swing.Box;
import javax.swing.BoxLayout;
import javax.swing.JButton;
import javax.swing.JComponent;
import javax.swing.JLabel;
import javax.swing.JPanel;
import javax.swing.JScrollPane;
import javax.swing.SwingConstants;
import javax.swing.SwingUtilities;
import javax.swing.Timer;
import javax.swing.border.EmptyBorder;

/**
 * Ana Merkez ekrani: bagli degilken Wi-Fi ve Bluetooth QR eslestirme ekranini,
 * bagliyken Bento duzenli canli medya, son pano, hizli erisim ve bildirim merkezini gosterir.
 */
public class HomeView extends JPanel {
    private static final String CARD_QR = "QR";
    private static final String CARD_BT = "BT";
    private static final String CARD_CONNECTED = "CONNECTED";

    private static final String BT_QR_READY = "BT_QR_READY";
    private static final String BT_QR_WAIT = "BT_QR_WAIT";

    private enum TileKind {
        SCREEN,
        MOUSE,
        GAMEPAD,
        FILES,
        CLIPBOARD,
        NOTIFICATIONS
    }

    private final Runnable openClipboardAction;
    private final Runnable openFilesAction;
    private final Runnable openNotificationsAction;
    private final Runnable openScreenAction;
    private final Runnable openMouseAction;
    private final Runnable openGamepadAction;
    private final Consumer<ConnectionMode> onModeSelected;
    private final Runnable onRegeneratePairing;
    private final Consumer<String> onCopyText;
    private final Runnable onSendDesktopClipboard;
    private final Runnable onDisconnect;
    private final Consumer<String> onMediaCommand;

    private String currentPairingCode = "000-000";
    private PairingPayload lastPayload;
    private boolean lastBtAvailable = false;
    private String lastBtStatusText = "Bluetooth hazırlanıyor...";
    private String lastBtAddress = "";
    private ClipboardItem latestClipboardItem;

    private JPanel headerPanel;
    private JPanel headerTitleBox;
    private JPanel headerModeWrap;
    private JLabel headerTitleLabel;
    private JLabel headerSubLabel;
    private SegmentedControl modeSwitcher;
    private boolean headerStacked = false;
    private CardLayout modeCards;
    private JPanel modePanel;

    private QrCodePanel qrCodePanel;
    private JLabel pairingCodeLabel;
    private JLabel endpointLabel;

    private CardLayout btQrCards;
    private JPanel btQrSlotPanel;
    private QrCodePanel btQrCodePanel;
    private JLabel btQrCaptionLabel;
    private JLabel btQrWaitTitleLabel;
    private JLabel btPairingCodeLabel;
    private JLabel btStatusDotLabel;
    private JLabel btStatusTextLabel;

    private JLabel statusDotLabel;
    private JLabel statusSummaryLabel;
    private JLabel latestSnippetLabel;

    // Bento Hero Baglanti Karti
    private RoundedPanel heroBar;
    private JPanel heroLeftPanel;
    private JPanel heroRightPanel;
    private JLabel heroDeviceLabel;
    private RoundedPanel heroTransportPill;
    private JLabel heroTransportLabel;
    private StyledButton heroScreenBtn;

    // Responsive Bento kaplari
    private JScrollPane bentoScrollPane;
    private JPanel bentoColumnsPanel;
    private JPanel bentoLeftCol;
    private JPanel bentoRightCol;
    private RoundedPanel lastClipCardPanel;
    private JPanel quickTilesGrid;
    private RoundedPanel notifsCardPanel;
    private RoundedPanel btContainerPanel;
    private JPanel btLeftQrCol;
    private JPanel btRightCol;
    private boolean isConnectedState = false;
    private boolean bentoSingleColumn = false;
    private boolean heroStacked = false;
    private int quickTileCols = 3;
    private boolean btStacked = false;

    // Bento Zengin Medya Karti Bilesenleri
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

    // Bento Son Pano Karti Bilesenleri
    private RoundedPanel lastClipSourceBadge;
    private JLabel lastClipSourceLabel;
    private JLabel lastClipTimeLabel;
    private JLabel lastClipBodyLabel;
    private StyledButton lastClipCopyBtn;

    // Bento Bildirim Karti Bilesenleri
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
            Consumer<ConnectionMode> onModeSelected,
            Runnable onRegeneratePairing,
            Consumer<String> onCopyText,
            Runnable onSendDesktopClipboard,
            Runnable onDisconnect,
            Consumer<String> onMediaCommand
    ) {
        this.openClipboardAction = openClipboardAction;
        this.openFilesAction = openFilesAction;
        this.openNotificationsAction = openNotificationsAction;
        this.openScreenAction = openScreenAction;
        this.openMouseAction = openMouseAction;
        this.openGamepadAction = openGamepadAction;
        this.onModeSelected = onModeSelected;
        this.onRegeneratePairing = onRegeneratePairing;
        this.onCopyText = onCopyText;
        this.onSendDesktopClipboard = onSendDesktopClipboard;
        this.onDisconnect = onDisconnect;
        this.onMediaCommand = onMediaCommand;

        setOpaque(false);
        setLayout(new BorderLayout(0, 14));
        setBorder(new EmptyBorder(20, 26, 18, 26));

        add(buildHeader(), BorderLayout.NORTH);
        add(buildCenter(), BorderLayout.CENTER);
        add(buildFooter(), BorderLayout.SOUTH);
        updateLatestItem(null);

        mediaTickTimer = new Timer(1000, e -> tickMediaProgress());
        mediaTickTimer.setRepeats(true);

        addComponentListener(new ComponentAdapter() {
            @Override
            public void componentResized(ComponentEvent e) {
                applyResponsiveLayout();
            }

            @Override
            public void componentShown(ComponentEvent e) {
                applyResponsiveLayout();
            }
        });
    }

    public void refreshResponsiveLayout() {
        applyResponsiveLayout();
    }

    private void applyResponsiveLayout() {
        int hostW = getWidth();
        if (hostW <= 0) {
            return;
        }
        float scale = Math.max(0.85f, Theme.getScale());
        int contentW = Math.max(260, hostW - 52);

        // 0. Baslik: bagli degilken dar alanda sekme seciciyi alta indir.
        if (headerPanel != null && headerTitleBox != null && headerModeWrap != null) {
            boolean wantHeaderStack = modeSwitcher != null && modeSwitcher.isVisible() && contentW < Math.round(520 * scale);
            if (wantHeaderStack != headerStacked) {
                headerStacked = wantHeaderStack;
                headerPanel.removeAll();
                if (headerStacked) {
                    headerPanel.setLayout(new BorderLayout(0, 8));
                    headerModeWrap.setLayout(new FlowLayout(FlowLayout.LEFT, 0, 0));
                    headerPanel.add(headerTitleBox, BorderLayout.NORTH);
                    headerPanel.add(headerModeWrap, BorderLayout.SOUTH);
                } else {
                    headerPanel.setLayout(new BorderLayout(12, 0));
                    headerModeWrap.setLayout(new FlowLayout(FlowLayout.RIGHT, 0, 0));
                    headerPanel.add(headerTitleBox, BorderLayout.CENTER);
                    headerPanel.add(headerModeWrap, BorderLayout.EAST);
                }
                headerPanel.revalidate();
            }
        }

        // 1. Alt footer'daki 'Son pano' ozetini bagli modda (zaten Son Pano karti var) veya dar pencerede gizle.
        if (latestSnippetLabel != null) {
            latestSnippetLabel.setVisible(!isConnectedState && contentW >= Math.round(620 * scale));
        }

        // 2. Hero karti: dar alanda cihaz rozetleri ustte, butonlar altta 2 satir olsun.
        if (heroBar != null && heroLeftPanel != null && heroRightPanel != null) {
            boolean wantHeroStack = contentW < Math.round(500 * scale);
            if (wantHeroStack != heroStacked) {
                heroStacked = wantHeroStack;
                heroBar.removeAll();
                if (heroStacked) {
                    heroBar.setLayout(new BorderLayout(0, 8));
                    heroRightPanel.setLayout(new WrapLayout(FlowLayout.LEFT, 8, 2));
                    heroBar.add(heroLeftPanel, BorderLayout.NORTH);
                    heroBar.add(heroRightPanel, BorderLayout.SOUTH);
                } else {
                    heroBar.setLayout(new BorderLayout(12, 0));
                    heroRightPanel.setLayout(new FlowLayout(FlowLayout.RIGHT, 8, 0));
                    heroBar.add(heroLeftPanel, BorderLayout.CENTER);
                    heroBar.add(heroRightPanel, BorderLayout.EAST);
                }
                heroBar.revalidate();
            }
        }

        // 3. Bento 2-sutun <-> 1-sutun responsive gecisi.
        if (bentoColumnsPanel != null && bentoLeftCol != null && bentoRightCol != null) {
            boolean wantSingle = contentW < Math.round(550 * scale);
            if (wantSingle != bentoSingleColumn) {
                bentoSingleColumn = wantSingle;
                rebuildBentoColumns();
            }
        }

        // 4. Hizli Karolar sutun sayisi: geniste 3x2, daralinca 2x3 (metin kesilmesini tamamen onler).
        if (quickTilesGrid != null) {
            int tileAreaW = bentoSingleColumn ? contentW : Math.round(contentW * 0.46f);
            int desiredCols = (tileAreaW < Math.round(415 * scale)) ? 2 : 3;
            if (desiredCols != quickTileCols) {
                quickTileCols = desiredCols;
                quickTilesGrid.setLayout(new GridLayout(0, desiredCols, 10, 10));
                quickTilesGrid.revalidate();
            }
        }

        // 5. Bluetooth karti: dar pencerede QR uste, bilgi alta gecsin.
        if (btContainerPanel != null && btLeftQrCol != null && btRightCol != null) {
            boolean wantBtStack = contentW < Math.round(515 * scale);
            if (wantBtStack != btStacked) {
                btStacked = wantBtStack;
                btContainerPanel.removeAll();
                if (btStacked) {
                    btContainerPanel.setLayout(new BorderLayout(0, 16));
                    btContainerPanel.add(btLeftQrCol, BorderLayout.NORTH);
                    btContainerPanel.add(btRightCol, BorderLayout.CENTER);
                } else {
                    btContainerPanel.setLayout(new BorderLayout(24, 0));
                    btContainerPanel.add(btLeftQrCol, BorderLayout.WEST);
                    btContainerPanel.add(btRightCol, BorderLayout.CENTER);
                }
                btContainerPanel.revalidate();
            }
        }

        revalidate();
        repaint();
    }

    private void rebuildBentoColumns() {
        bentoColumnsPanel.removeAll();
        bentoLeftCol.removeAll();
        bentoRightCol.removeAll();

        if (bentoSingleColumn) {
            bentoColumnsPanel.setLayout(new BoxLayout(bentoColumnsPanel, BoxLayout.Y_AXIS));
            mediaCard.setAlignmentX(Component.LEFT_ALIGNMENT);
            quickTilesGrid.setAlignmentX(Component.LEFT_ALIGNMENT);
            lastClipCardPanel.setAlignmentX(Component.LEFT_ALIGNMENT);
            notifsCardPanel.setAlignmentX(Component.LEFT_ALIGNMENT);

            bentoColumnsPanel.add(mediaCard);
            bentoColumnsPanel.add(Box.createVerticalStrut(12));
            bentoColumnsPanel.add(quickTilesGrid);
            bentoColumnsPanel.add(Box.createVerticalStrut(12));
            bentoColumnsPanel.add(lastClipCardPanel);
            bentoColumnsPanel.add(Box.createVerticalStrut(12));
            bentoColumnsPanel.add(notifsCardPanel);
        } else {
            bentoColumnsPanel.setLayout(new GridBagLayout());
            bentoLeftCol.add(mediaCard);
            bentoLeftCol.add(Box.createVerticalStrut(12));
            bentoLeftCol.add(lastClipCardPanel);
            bentoLeftCol.add(Box.createVerticalGlue());

            bentoRightCol.add(quickTilesGrid);
            bentoRightCol.add(Box.createVerticalStrut(12));
            bentoRightCol.add(notifsCardPanel);
            bentoRightCol.add(Box.createVerticalGlue());

            GridBagConstraints gbc = new GridBagConstraints();
            gbc.gridy = 0;
            gbc.fill = GridBagConstraints.BOTH;
            gbc.anchor = GridBagConstraints.NORTH;
            gbc.weighty = 1.0;

            gbc.gridx = 0;
            gbc.weightx = 0.52;
            gbc.insets = new Insets(0, 0, 0, 7);
            bentoColumnsPanel.add(bentoLeftCol, gbc);

            gbc.gridx = 1;
            gbc.weightx = 0.48;
            gbc.insets = new Insets(0, 7, 0, 0);
            bentoColumnsPanel.add(bentoRightCol, gbc);
        }
        bentoColumnsPanel.revalidate();
    }

    private JPanel buildHeader() {
        headerPanel = new JPanel(new BorderLayout(12, 0));
        headerPanel.setOpaque(false);

        headerTitleBox = new JPanel();
        headerTitleBox.setOpaque(false);
        headerTitleBox.setLayout(new BoxLayout(headerTitleBox, BoxLayout.Y_AXIS));
        headerTitleBox.setMinimumSize(new Dimension(0, 0));

        headerTitleLabel = new JLabel("Cihaz Bağlantısı");
        headerTitleLabel.setFont(Theme.FONT_SECTION);
        headerTitleLabel.setForeground(Theme.TEXT_PRIMARY);
        headerTitleLabel.setMinimumSize(new Dimension(0, 0));

        headerSubLabel = new JLabel("Telefonu QR kod veya eşleştirme kodu ile aynı ağdan ya da Bluetooth ile bağlayın");
        headerSubLabel.setFont(Theme.FONT_SMALL);
        headerSubLabel.setForeground(Theme.TEXT_SECONDARY);
        headerSubLabel.setMinimumSize(new Dimension(0, 0));

        headerTitleBox.add(headerTitleLabel);
        headerTitleBox.add(Box.createVerticalStrut(3));
        headerTitleBox.add(headerSubLabel);

        modeSwitcher = new SegmentedControl(
                List.of("QR / Yerel Ağ", "Bluetooth"),
                index -> onModeSelected.accept(index == 0 ? ConnectionMode.QR_WIFI : ConnectionMode.BLUETOOTH)
        );

        headerModeWrap = new JPanel(new FlowLayout(FlowLayout.RIGHT, 0, 0));
        headerModeWrap.setOpaque(false);
        headerModeWrap.add(modeSwitcher);

        headerPanel.add(headerTitleBox, BorderLayout.CENTER);
        headerPanel.add(headerModeWrap, BorderLayout.EAST);
        return headerPanel;
    }

    private JPanel buildCenter() {
        modeCards = new CardLayout();
        modePanel = new JPanel(modeCards);
        modePanel.setOpaque(false);
        modePanel.add(buildQrPane(), CARD_QR);
        modePanel.add(buildBluetoothPane(), CARD_BT);
        modePanel.add(buildConnectedDashboardPane(), CARD_CONNECTED);
        return modePanel;
    }

    private JComponent buildConnectedDashboardPane() {
        JPanel bentoRoot = new JPanel();
        bentoRoot.setOpaque(false);
        bentoRoot.setLayout(new BoxLayout(bentoRoot, BoxLayout.Y_AXIS));
        bentoRoot.setBorder(new EmptyBorder(2, 0, 6, 4));

        // 1. HERO BAGLANTI KARTI (Cihaz + Aktif Kanal + Hizli Aksiyonlar)
        heroBar = new RoundedPanel(18, Theme.BG_CARD, Theme.BORDER, new BorderLayout(12, 0));
        heroBar.setBorder(new EmptyBorder(12, 16, 12, 16));
        heroBar.setAlignmentX(Component.LEFT_ALIGNMENT);

        heroLeftPanel = new JPanel(new WrapLayout(FlowLayout.LEFT, 8, 2));
        heroLeftPanel.setOpaque(false);
        heroLeftPanel.setMinimumSize(new Dimension(0, 0));

        JLabel greenDot = new JLabel("●");
        greenDot.setFont(Theme.FONT_SMALL);
        greenDot.setForeground(Theme.SUCCESS);

        heroDeviceLabel = new JLabel("Telefon");
        heroDeviceLabel.setFont(Theme.FONT_TITLE);
        heroDeviceLabel.setForeground(Theme.TEXT_PRIMARY);
        heroDeviceLabel.setMinimumSize(new Dimension(0, 0));

        heroTransportPill = new RoundedPanel(10, Theme.DESKTOP_BADGE_BG, new Color(59, 130, 246, 90), new FlowLayout(FlowLayout.CENTER, 9, 2));
        heroTransportLabel = new JLabel("Wi-Fi");
        heroTransportLabel.setFont(Theme.FONT_SMALL_BOLD);
        heroTransportLabel.setForeground(Theme.DESKTOP_BADGE_FG);
        heroTransportPill.add(heroTransportLabel);

        RoundedPanel encPill = new RoundedPanel(10, Theme.SUCCESS_BG, new Color(34, 197, 94, 90), new FlowLayout(FlowLayout.CENTER, 9, 2));
        JLabel encLabel = new JLabel("AES-256-GCM");
        encLabel.setFont(Theme.FONT_SMALL);
        encLabel.setForeground(Theme.SUCCESS);
        encPill.add(encLabel);

        heroLeftPanel.add(greenDot);
        heroLeftPanel.add(heroDeviceLabel);
        heroLeftPanel.add(heroTransportPill);
        heroLeftPanel.add(encPill);

        heroRightPanel = new JPanel(new FlowLayout(FlowLayout.RIGHT, 8, 0));
        heroRightPanel.setOpaque(false);

        heroScreenBtn = new StyledButton("Ekranı Yansıt", Theme.ACCENT, Theme.ACCENT_HOVER, Color.WHITE, 10, Theme.FONT_SMALL_BOLD);
        heroScreenBtn.setMinHeight(32);
        heroScreenBtn.setMargin(new Insets(5, 13, 5, 13));
        heroScreenBtn.addActionListener(e -> openScreenAction.run());

        StyledButton heroSendClipBtn = new StyledButton("Panoyu Gönder", Theme.BG_CARD_ALT, Theme.BORDER, Theme.TEXT_PRIMARY, 10, Theme.FONT_SMALL_BOLD, Theme.BORDER);
        heroSendClipBtn.setMinHeight(32);
        heroSendClipBtn.setMargin(new Insets(5, 13, 5, 13));
        heroSendClipBtn.addActionListener(e -> onSendDesktopClipboard.run());

        heroRightPanel.add(heroScreenBtn);
        heroRightPanel.add(heroSendClipBtn);

        heroBar.add(heroLeftPanel, BorderLayout.CENTER);
        heroBar.add(heroRightPanel, BorderLayout.EAST);

        // 2. BENTO RESPONSIVE IZGARA (Geniste 2 sutun, darda 1 sutun)
        bentoColumnsPanel = new JPanel(new GridBagLayout());
        bentoColumnsPanel.setOpaque(false);
        bentoColumnsPanel.setAlignmentX(Component.LEFT_ALIGNMENT);

        bentoLeftCol = new JPanel();
        bentoLeftCol.setOpaque(false);
        bentoLeftCol.setLayout(new BoxLayout(bentoLeftCol, BoxLayout.Y_AXIS));
        bentoLeftCol.setMinimumSize(new Dimension(0, 0));

        bentoRightCol = new JPanel();
        bentoRightCol.setOpaque(false);
        bentoRightCol.setLayout(new BoxLayout(bentoRightCol, BoxLayout.Y_AXIS));
        bentoRightCol.setMinimumSize(new Dimension(0, 0));

        mediaCard = buildHeroMediaCard();
        mediaCard.setAlignmentX(Component.LEFT_ALIGNMENT);

        lastClipCardPanel = buildLastClipCard();
        lastClipCardPanel.setAlignmentX(Component.LEFT_ALIGNMENT);

        quickTilesGrid = buildBentoQuickTiles();
        quickTilesGrid.setAlignmentX(Component.LEFT_ALIGNMENT);

        notifsCardPanel = buildNotificationsCard();
        notifsCardPanel.setAlignmentX(Component.LEFT_ALIGNMENT);

        rebuildBentoColumns();

        bentoRoot.add(heroBar);
        bentoRoot.add(Box.createVerticalStrut(12));
        bentoRoot.add(bentoColumnsPanel);

        ScrollablePanel wrapNorth = new ScrollablePanel(new BorderLayout());
        wrapNorth.add(bentoRoot, BorderLayout.NORTH);

        bentoScrollPane = new JScrollPane(wrapNorth);
        bentoScrollPane.setOpaque(false);
        bentoScrollPane.getViewport().setOpaque(false);
        ModernScrollBarUI.styleScrollPane(bentoScrollPane, false);

        updatePhoneNotifications(List.of());
        return bentoScrollPane;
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
        mediaPlayerLabel = new JLabel("Telefonda Çalan Medya · Boşta");
        mediaPlayerLabel.putClientProperty("html.disable", Boolean.TRUE);
        mediaPlayerLabel.setFont(Theme.FONT_SMALL);
        mediaPlayerLabel.setForeground(Theme.TEXT_SECONDARY);
        mediaPlayerLabel.setMinimumSize(new Dimension(0, 0));
        badgeRow.add(mediaBadgeDot, BorderLayout.WEST);
        badgeRow.add(mediaPlayerLabel, BorderLayout.CENTER);

        mediaTitleLabel = new JLabel("Telefonda şu an çalan medya yok");
        mediaTitleLabel.putClientProperty("html.disable", Boolean.TRUE);
        mediaTitleLabel.setFont(Theme.FONT_TITLE);
        mediaTitleLabel.setForeground(Theme.TEXT_PRIMARY);
        mediaTitleLabel.setAlignmentX(Component.LEFT_ALIGNMENT);
        mediaTitleLabel.setMinimumSize(new Dimension(0, 0));
        mediaTitleLabel.setToolTipText("Telefonda şu an çalan medya yok");

        mediaSubtitleLabel = new JLabel("Spotify, YouTube Music veya başka bir oynatıcı açıldığında burada görünür");
        mediaSubtitleLabel.putClientProperty("html.disable", Boolean.TRUE);
        mediaSubtitleLabel.setFont(Theme.FONT_SMALL);
        mediaSubtitleLabel.setForeground(Theme.TEXT_SECONDARY);
        mediaSubtitleLabel.setAlignmentX(Component.LEFT_ALIGNMENT);
        mediaSubtitleLabel.setMinimumSize(new Dimension(0, 0));
        mediaSubtitleLabel.setToolTipText("Spotify, YouTube Music veya başka bir oynatıcı açıldığında burada görünür");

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
        prevBtn.setToolTipText("Önceki parça");
        prevBtn.addActionListener(e -> onMediaCommand.accept("PREVIOUS"));

        mediaPlayPauseBtn = new CircleMediaButton(CircleMediaButton.Kind.PLAY, true, 42);
        mediaPlayPauseBtn.setToolTipText("Oynat / Duraklat");
        mediaPlayPauseBtn.addActionListener(e -> onMediaCommand.accept("PLAY_PAUSE"));

        CircleMediaButton nextBtn = new CircleMediaButton(CircleMediaButton.Kind.NEXT, false, 34);
        nextBtn.setToolTipText("Sonraki parça");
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

        JLabel title = new JLabel("Son Pano");
        title.setFont(Theme.FONT_BODY_BOLD);
        title.setForeground(Theme.TEXT_PRIMARY);

        lastClipSourceBadge = new RoundedPanel(8, Theme.PHONE_BADGE_BG, null, new FlowLayout(FlowLayout.CENTER, 7, 1));
        lastClipSourceLabel = new JLabel("Boş");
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

        lastClipCopyBtn = new StyledButton("Kopyala", Theme.BG_INPUT, Theme.BG_CARD_ALT, Theme.ACCENT, 8, Theme.FONT_SMALL, Theme.BORDER);
        lastClipCopyBtn.setMinHeight(24);
        lastClipCopyBtn.setMargin(new Insets(3, 10, 3, 10));
        lastClipCopyBtn.addActionListener(e -> {
            if (latestClipboardItem != null) {
                onCopyText.accept(latestClipboardItem.content());
            }
        });
        lastClipCopyBtn.setVisible(false);

        StyledButton openAllBtn = new StyledButton("Geçmiş", Theme.BG_CARD_ALT, Theme.BORDER, Theme.TEXT_SECONDARY, 8, Theme.FONT_SMALL, Theme.BORDER);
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
        bodyBox.setToolTipText("Kopyalamak için tıklayın");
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

        lastClipBodyLabel = new JLabel("Henüz senkronize edilen pano metni yok.");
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

    private JPanel buildBentoQuickTiles() {
        JPanel grid = new JPanel(new GridLayout(0, 3, 10, 10));
        grid.setOpaque(false);

        grid.add(buildQuickTile(TileKind.SCREEN, "Ekran Yansıt", "H.264 canlı", BrandIcons.accentFor(BrandIcons.Kind.SCREEN), openScreenAction));
        grid.add(buildQuickTile(TileKind.MOUSE, "Uzak Fare", "Touchpad", BrandIcons.accentFor(BrandIcons.Kind.MOUSE), openMouseAction));
        grid.add(buildQuickTile(TileKind.GAMEPAD, "Oyun Kolu", "Xbox 360", BrandIcons.accentFor(BrandIcons.Kind.GAMEPAD), openGamepadAction));
        grid.add(buildQuickTile(TileKind.FILES, "Dosyalar", "Gönder / Al", BrandIcons.accentFor(BrandIcons.Kind.FILES), openFilesAction));
        grid.add(buildQuickTile(TileKind.CLIPBOARD, "Panolar", "Geçmiş", BrandIcons.accentFor(BrandIcons.Kind.CLIPBOARD), openClipboardAction));
        grid.add(buildQuickTile(TileKind.NOTIFICATIONS, "Bildirimler", "Akış", BrandIcons.accentFor(BrandIcons.Kind.NOTIFICATIONS), openNotificationsAction));

        return grid;
    }

    private JPanel buildQuickTile(TileKind kind, String title, String sub, Color accentColor, Runnable action) {
        RoundedPanel tile = new RoundedPanel(16, Theme.BG_CARD, Theme.BORDER, new BorderLayout(0, 8));
        tile.setBorder(new EmptyBorder(12, 12, 12, 12));
        tile.setCursor(Cursor.getPredefinedCursor(Cursor.HAND_CURSOR));
        tile.setMinimumSize(new Dimension(0, 0));
        tile.setToolTipText(title + " — " + sub);

        JPanel badgeRow = new JPanel(new FlowLayout(FlowLayout.LEFT, 0, 0));
        badgeRow.setOpaque(false);
        TileIconBadge iconBadge = new TileIconBadge(kind, accentColor);
        badgeRow.add(iconBadge);

        JPanel textCol = new JPanel();
        textCol.setOpaque(false);
        textCol.setLayout(new BoxLayout(textCol, BoxLayout.Y_AXIS));
        textCol.setMinimumSize(new Dimension(0, 0));

        JLabel t = new JLabel(title);
        t.setFont(Theme.FONT_BODY_BOLD);
        t.setForeground(Theme.TEXT_PRIMARY);
        t.setAlignmentX(Component.LEFT_ALIGNMENT);
        t.setMinimumSize(new Dimension(0, 0));

        JLabel s = new JLabel(sub);
        s.setFont(Theme.FONT_SMALL);
        s.setForeground(Theme.TEXT_MUTED);
        s.setAlignmentX(Component.LEFT_ALIGNMENT);
        s.setMinimumSize(new Dimension(0, 0));

        textCol.add(t);
        textCol.add(Box.createVerticalStrut(1));
        textCol.add(s);

        tile.add(badgeRow, BorderLayout.NORTH);
        tile.add(textCol, BorderLayout.SOUTH);

        MouseAdapter clicker = new MouseAdapter() {
            @Override
            public void mouseClicked(MouseEvent e) {
                action.run();
            }

            @Override
            public void mouseEntered(MouseEvent e) {
                tile.setBackground(Theme.BG_CARD_ALT);
                tile.setBorderColor(accentColor);
            }

            @Override
            public void mouseExited(MouseEvent e) {
                tile.setBackground(Theme.BG_CARD);
                tile.setBorderColor(Theme.BORDER);
            }
        };
        tile.addMouseListener(clicker);
        iconBadge.addMouseListener(clicker);
        t.addMouseListener(clicker);
        s.addMouseListener(clicker);
        return tile;
    }

    private RoundedPanel buildNotificationsCard() {
        RoundedPanel notifsCard = new RoundedPanel(18, Theme.BG_CARD, Theme.BORDER, new BorderLayout(0, 10));
        notifsCard.setBorder(new EmptyBorder(14, 16, 14, 16));

        JPanel notifsTop = new JPanel(new BorderLayout(8, 0));
        notifsTop.setOpaque(false);
        JLabel notifsTitle = new JLabel("Telefondan Son Bildirimler");
        notifsTitle.setFont(Theme.FONT_BODY_BOLD);
        notifsTitle.setForeground(Theme.TEXT_PRIMARY);
        notifsTitle.setMinimumSize(new Dimension(0, 0));
        StyledButton viewAllBtn = new StyledButton("Tümünü Gör", Theme.BG_CARD_ALT, Theme.BORDER, Theme.ACCENT, 8, Theme.FONT_SMALL, Theme.BORDER);
        viewAllBtn.setMinHeight(24);
        viewAllBtn.setMargin(new Insets(3, 10, 3, 10));
        viewAllBtn.addActionListener(e -> openNotificationsAction.run());
        notifsTop.add(notifsTitle, BorderLayout.CENTER);
        notifsTop.add(viewAllBtn, BorderLayout.EAST);

        recentNotifsList = new JPanel();
        recentNotifsList.setOpaque(false);
        recentNotifsList.setLayout(new BoxLayout(recentNotifsList, BoxLayout.Y_AXIS));

        notifsCard.add(notifsTop, BorderLayout.NORTH);
        notifsCard.add(recentNotifsList, BorderLayout.CENTER);
        return notifsCard;
    }

    private JComponent buildQrPane() {
        JPanel pane = new JPanel();
        pane.setOpaque(false);
        pane.setLayout(new BoxLayout(pane, BoxLayout.Y_AXIS));
        pane.setBorder(new EmptyBorder(8, 4, 8, 4));

        RoundedPanel qrHolder = new RoundedPanel(24, Theme.BG_CARD, Theme.BORDER);
        qrHolder.setLayout(new FlowLayout(FlowLayout.CENTER, 14, 14));
        qrHolder.setAlignmentX(Component.CENTER_ALIGNMENT);

        qrCodePanel = new QrCodePanel("agabridge://pair");
        qrHolder.add(qrCodePanel);

        RoundedPanel codeBadge = new RoundedPanel(12, Theme.BG_CARD, Theme.BORDER, new FlowLayout(FlowLayout.CENTER, 14, 5));
        codeBadge.setAlignmentX(Component.CENTER_ALIGNMENT);
        codeBadge.setCursor(Cursor.getPredefinedCursor(Cursor.HAND_CURSOR));
        codeBadge.setToolTipText("Kodu kopyalamak için tıklayın");

        pairingCodeLabel = new JLabel("Eşleştirme Kodu: 000-000");
        pairingCodeLabel.setFont(Theme.FONT_MONO);
        pairingCodeLabel.setForeground(Theme.TEXT_PRIMARY);
        pairingCodeLabel.setCursor(Cursor.getPredefinedCursor(Cursor.HAND_CURSOR));
        pairingCodeLabel.setToolTipText("Kodu kopyalamak için tıklayın");
        codeBadge.add(pairingCodeLabel);

        MouseAdapter copyBadgeListener = new MouseAdapter() {
            @Override
            public void mouseClicked(MouseEvent e) {
                onCopyText.accept(currentPairingCode);
            }

            @Override
            public void mouseEntered(MouseEvent e) {
                codeBadge.setBackground(Theme.BG_CARD_ALT);
                codeBadge.setBorderColor(Theme.ACCENT);
            }

            @Override
            public void mouseExited(MouseEvent e) {
                codeBadge.setBackground(Theme.BG_CARD);
                codeBadge.setBorderColor(Theme.BORDER);
            }
        };
        codeBadge.addMouseListener(copyBadgeListener);
        pairingCodeLabel.addMouseListener(copyBadgeListener);

        endpointLabel = new JLabel("Yerel Adres: 127.0.0.1:8765");
        endpointLabel.setFont(Theme.FONT_SMALL);
        endpointLabel.setForeground(Theme.TEXT_MUTED);
        endpointLabel.setAlignmentX(Component.CENTER_ALIGNMENT);
        endpointLabel.setMinimumSize(new Dimension(0, 0));

        JLabel hint = new JLabel("<html><div style='text-align:center;'>Telefon uygulamasından QR kodu okutun<br>veya aynı Wi-Fi ağında kodu girin.</div></html>");
        hint.setFont(Theme.FONT_SMALL);
        hint.setForeground(Theme.TEXT_SECONDARY);
        hint.setHorizontalAlignment(SwingConstants.CENTER);
        hint.setAlignmentX(Component.CENTER_ALIGNMENT);
        hint.setMinimumSize(new Dimension(0, 0));

        JPanel qrActions = new JPanel(new WrapLayout(FlowLayout.CENTER, 10, 6));
        qrActions.setOpaque(false);
        qrActions.setAlignmentX(Component.CENTER_ALIGNMENT);

        StyledButton copyCodeBtn = new StyledButton(
                "Kodu Kopyala",
                Theme.ACCENT,
                Theme.ACCENT_HOVER,
                Color.WHITE,
                12,
                Theme.FONT_BODY_BOLD
        );
        copyCodeBtn.addActionListener(e -> onCopyText.accept(currentPairingCode));

        StyledButton refreshBtn = new StyledButton(
                "Yeni QR Oluştur",
                Theme.BG_CARD,
                Theme.BG_CARD_ALT,
                Theme.TEXT_PRIMARY,
                12,
                Theme.FONT_BODY_BOLD,
                Theme.BORDER
        );
        refreshBtn.addActionListener(e -> onRegeneratePairing.run());

        qrActions.add(copyCodeBtn);
        qrActions.add(refreshBtn);

        pane.add(Box.createVerticalStrut(8));
        pane.add(qrHolder);
        pane.add(Box.createVerticalStrut(12));
        pane.add(codeBadge);
        pane.add(Box.createVerticalStrut(6));
        pane.add(endpointLabel);
        pane.add(Box.createVerticalStrut(6));
        pane.add(hint);
        pane.add(Box.createVerticalStrut(10));
        pane.add(qrActions);
        pane.add(Box.createVerticalStrut(8));

        ScrollablePanel scrollWrap = new ScrollablePanel(new BorderLayout());
        scrollWrap.add(pane, BorderLayout.NORTH);

        JScrollPane scroll = new JScrollPane(scrollWrap);
        scroll.setOpaque(false);
        scroll.getViewport().setOpaque(false);
        ModernScrollBarUI.styleScrollPane(scroll, false);
        return scroll;
    }

    private JComponent buildBluetoothPane() {
        JPanel outer = new JPanel(new BorderLayout());
        outer.setOpaque(false);
        outer.setBorder(new EmptyBorder(10, 2, 10, 4));

        btContainerPanel = new RoundedPanel(22, Theme.BG_CARD, Theme.BORDER);
        btContainerPanel.setLayout(new BorderLayout(24, 0));
        btContainerPanel.setBorder(new EmptyBorder(20, 22, 20, 22));

        // Sol Sutun: Bluetooth QR Kodu veya Adaptor Bekleme Paneli
        btLeftQrCol = new JPanel();
        btLeftQrCol.setOpaque(false);
        btLeftQrCol.setLayout(new BoxLayout(btLeftQrCol, BoxLayout.Y_AXIS));

        btQrCards = new CardLayout();
        btQrSlotPanel = new JPanel(btQrCards);
        btQrSlotPanel.setOpaque(false);
        btQrSlotPanel.setAlignmentX(Component.CENTER_ALIGNMENT);

        RoundedPanel btQrFrame = new RoundedPanel(20, Theme.BG_INPUT, Theme.BORDER);
        btQrFrame.setLayout(new FlowLayout(FlowLayout.CENTER, 12, 12));
        btQrCodePanel = new QrCodePanel("agabridge://pair?mode=bt", 172);
        btQrFrame.add(btQrCodePanel);

        RoundedPanel btWaitFrame = new RoundedPanel(20, Theme.BG_INPUT, Theme.BORDER);
        btWaitFrame.setPreferredSize(new Dimension(196, 196));
        btWaitFrame.setMinimumSize(new Dimension(196, 196));
        btWaitFrame.setLayout(new BorderLayout());
        btWaitFrame.setBorder(new EmptyBorder(16, 16, 16, 16));
        btQrWaitTitleLabel = new JLabel(
                "<html><div style='text-align:center;line-height:1.4;'>Bluetooth adaptörü<br>bekleniyor</div></html>",
                SwingConstants.CENTER
        );
        btQrWaitTitleLabel.setFont(Theme.FONT_SMALL_BOLD);
        btQrWaitTitleLabel.setForeground(Theme.TEXT_MUTED);
        btWaitFrame.add(btQrWaitTitleLabel, BorderLayout.CENTER);

        btQrSlotPanel.add(btQrFrame, BT_QR_READY);
        btQrSlotPanel.add(btWaitFrame, BT_QR_WAIT);
        btQrCards.show(btQrSlotPanel, BT_QR_WAIT);

        btQrCaptionLabel = new JLabel("Bluetooth QR Kodu");
        btQrCaptionLabel.setFont(Theme.FONT_SMALL);
        btQrCaptionLabel.setForeground(Theme.TEXT_MUTED);
        btQrCaptionLabel.setAlignmentX(Component.CENTER_ALIGNMENT);

        btLeftQrCol.add(btQrSlotPanel);
        btLeftQrCol.add(Box.createVerticalStrut(8));
        btLeftQrCol.add(btQrCaptionLabel);

        // Sag Sutun: Durum + Eslestirme Kodu + Adimlar + Butonlar
        btRightCol = new JPanel();
        btRightCol.setOpaque(false);
        btRightCol.setLayout(new BoxLayout(btRightCol, BoxLayout.Y_AXIS));

        WrapLabel title = new WrapLabel("Bluetooth Bağlantısı (AES-256 Şifreli)", Theme.FONT_SECTION, Theme.TEXT_PRIMARY);

        JPanel statusRow = new JPanel(new BorderLayout(6, 0)) {
            @Override
            public Dimension getMaximumSize() {
                return new Dimension(Integer.MAX_VALUE, getPreferredSize().height);
            }
        };
        statusRow.setOpaque(false);
        statusRow.setAlignmentX(Component.LEFT_ALIGNMENT);
        btStatusDotLabel = new JLabel("●");
        btStatusDotLabel.setFont(Theme.FONT_SMALL);
        btStatusDotLabel.setForeground(Theme.WARNING);
        btStatusTextLabel = new JLabel("Bluetooth hazırlanıyor...");
        btStatusTextLabel.setFont(Theme.FONT_SMALL);
        btStatusTextLabel.setForeground(Theme.TEXT_SECONDARY);
        btStatusTextLabel.setMinimumSize(new Dimension(0, 0));
        statusRow.add(btStatusDotLabel, BorderLayout.WEST);
        statusRow.add(btStatusTextLabel, BorderLayout.CENTER);

        RoundedPanel codeBadge = new RoundedPanel(12, Theme.BG_INPUT, Theme.BORDER, new FlowLayout(FlowLayout.LEFT, 14, 6));
        codeBadge.setAlignmentX(Component.LEFT_ALIGNMENT);
        codeBadge.setCursor(Cursor.getPredefinedCursor(Cursor.HAND_CURSOR));
        codeBadge.setToolTipText("Kodu kopyalamak için tıklayın");
        btPairingCodeLabel = new JLabel("Eşleştirme Kodu: 000-000");
        btPairingCodeLabel.setFont(Theme.FONT_MONO);
        btPairingCodeLabel.setForeground(Theme.TEXT_PRIMARY);
        codeBadge.add(btPairingCodeLabel);
        MouseAdapter btCopyListener = new MouseAdapter() {
            @Override
            public void mouseClicked(MouseEvent e) {
                onCopyText.accept(currentPairingCode);
            }

            @Override
            public void mouseEntered(MouseEvent e) {
                codeBadge.setBackground(Theme.BG_CARD_ALT);
                codeBadge.setBorderColor(Theme.ACCENT);
            }

            @Override
            public void mouseExited(MouseEvent e) {
                codeBadge.setBackground(Theme.BG_INPUT);
                codeBadge.setBorderColor(Theme.BORDER);
            }
        };
        codeBadge.addMouseListener(btCopyListener);
        btPairingCodeLabel.addMouseListener(btCopyListener);

        JPanel codeWrap = new JPanel(new FlowLayout(FlowLayout.LEFT, 0, 0));
        codeWrap.setOpaque(false);
        codeWrap.setAlignmentX(Component.LEFT_ALIGNMENT);
        codeWrap.add(codeBadge);

        WrapLabel steps = new WrapLabel(
                "1. Telefonda QR Kod Tara ile kodu okutun; cihaz henüz eşli değilse otomatik eşleştirip bağlanır.\n"
                        + "2. Veya Bluetooth ile Bağlan penceresinden bilgisayarı seçip yukarıdaki 6 haneli kodu girin (Wi-Fi gerekmez).",
                Theme.FONT_SMALL,
                Theme.TEXT_SECONDARY
        );

        JPanel actions = new JPanel(new WrapLayout(FlowLayout.LEFT, 10, 6));
        actions.setOpaque(false);
        actions.setAlignmentX(Component.LEFT_ALIGNMENT);

        StyledButton copyBtn = new StyledButton("Kodu Kopyala", Theme.ACCENT, Theme.ACCENT_HOVER, Color.WHITE, 10, Theme.FONT_BODY_BOLD);
        copyBtn.addActionListener(e -> onCopyText.accept(currentPairingCode));

        StyledButton regenBtn = new StyledButton("Yeni Kod", Theme.BG_INPUT, Theme.BG_CARD_ALT, Theme.TEXT_PRIMARY, 10, Theme.FONT_BODY_BOLD, Theme.BORDER);
        regenBtn.addActionListener(e -> onRegeneratePairing.run());

        actions.add(copyBtn);
        actions.add(regenBtn);

        btRightCol.add(title);
        btRightCol.add(Box.createVerticalStrut(6));
        btRightCol.add(statusRow);
        btRightCol.add(Box.createVerticalStrut(12));
        btRightCol.add(codeWrap);
        btRightCol.add(Box.createVerticalStrut(10));
        btRightCol.add(steps);
        btRightCol.add(Box.createVerticalStrut(12));
        btRightCol.add(actions);

        btContainerPanel.add(btLeftQrCol, BorderLayout.WEST);
        btContainerPanel.add(btRightCol, BorderLayout.CENTER);

        outer.add(btContainerPanel, BorderLayout.NORTH);

        ScrollablePanel scrollWrap = new ScrollablePanel(new BorderLayout());
        scrollWrap.add(outer, BorderLayout.NORTH);

        JScrollPane scroll = new JScrollPane(scrollWrap);
        scroll.setOpaque(false);
        scroll.getViewport().setOpaque(false);
        ModernScrollBarUI.styleScrollPane(scroll, false);
        return scroll;
    }

    public void updateBluetoothStatus(boolean available, String statusText) {
        updateBluetoothStatus(available, statusText, this.lastBtAddress);
    }

    public void updateBluetoothStatus(boolean available, String statusText, String btAddress) {
        this.lastBtAvailable = available;
        this.lastBtStatusText = statusText == null ? "" : statusText;
        this.lastBtAddress = btAddress == null ? "" : btAddress.trim().toUpperCase(Locale.ROOT);

        if (btStatusDotLabel != null && btStatusTextLabel != null) {
            boolean poweredOff = lastBtStatusText.toLowerCase(Locale.ROOT).contains("kapalı");
            btStatusDotLabel.setForeground(available ? (poweredOff ? Theme.WARNING : Theme.SUCCESS) : Theme.DANGER);
            btStatusTextLabel.setText(lastBtStatusText.isBlank() ? "Bluetooth durumu bilinmiyor" : lastBtStatusText);
        }
        refreshBluetoothQrView();
    }

    private void refreshBluetoothQrView() {
        if (btQrCards == null || btQrSlotPanel == null || btQrCodePanel == null) {
            return;
        }
        boolean poweredOff = lastBtStatusText.toLowerCase(Locale.ROOT).contains("kapalı");
        if (lastBtAvailable && !poweredOff && lastPayload != null) {
            btQrCodePanel.setSeed(lastPayload.toBluetoothQrUri(lastBtAddress));
            btQrCards.show(btQrSlotPanel, BT_QR_READY);
            if (btQrCaptionLabel != null) {
                btQrCaptionLabel.setText(lastBtAddress.isEmpty()
                        ? "Bluetooth QR Kodu"
                        : "BT MAC: " + lastBtAddress);
            }
        } else {
            btQrCards.show(btQrSlotPanel, BT_QR_WAIT);
            if (btQrWaitTitleLabel != null) {
                btQrWaitTitleLabel.setText(poweredOff
                        ? "<html><div style='text-align:center;'>Bluetooth kapalı<br>Açınca QR hazır olur</div></html>"
                        : "<html><div style='text-align:center;'>Bluetooth adaptörü<br>bekleniyor</div></html>");
            }
            if (btQrCaptionLabel != null) {
                btQrCaptionLabel.setText("Bluetooth QR Kodu");
            }
        }
    }

    private JPanel buildFooter() {
        JPanel footer = new JPanel(new BorderLayout(12, 0));
        footer.setOpaque(false);
        footer.setBorder(BorderFactory.createCompoundBorder(
                BorderFactory.createMatteBorder(1, 0, 0, 0, Theme.BORDER_SUBTLE),
                new EmptyBorder(10, 0, 0, 0)
        ));

        JPanel left = new JPanel(new BorderLayout(8, 0));
        left.setOpaque(false);
        left.setMinimumSize(new Dimension(0, 0));

        statusDotLabel = new JLabel("●");
        statusDotLabel.setFont(Theme.FONT_SMALL);
        statusDotLabel.setForeground(Theme.WARNING);

        statusSummaryLabel = new JLabel("Bağlantı bekleniyor");
        statusSummaryLabel.setFont(Theme.FONT_SMALL);
        statusSummaryLabel.setForeground(Theme.TEXT_SECONDARY);
        statusSummaryLabel.setMinimumSize(new Dimension(0, 0));

        left.add(statusDotLabel, BorderLayout.WEST);
        left.add(statusSummaryLabel, BorderLayout.CENTER);

        JPanel right = new JPanel(new FlowLayout(FlowLayout.RIGHT, 10, 0));
        right.setOpaque(false);

        latestSnippetLabel = new JLabel("Son pano: -");
        latestSnippetLabel.putClientProperty("html.disable", Boolean.TRUE);
        latestSnippetLabel.setFont(Theme.FONT_SMALL);
        latestSnippetLabel.setForeground(Theme.TEXT_MUTED);

        StyledButton goClipBtn = new StyledButton("Panoları Aç", Theme.BG_CARD, Theme.BG_CARD_ALT, Theme.TEXT_PRIMARY, 10, Theme.FONT_SMALL, Theme.BORDER);
        goClipBtn.addActionListener(e -> openClipboardAction.run());

        right.add(latestSnippetLabel);
        right.add(goClipBtn);

        footer.add(left, BorderLayout.CENTER);
        footer.add(right, BorderLayout.EAST);
        return footer;
    }

    public void renderConnectionState(ConnectionState state) {
        renderConnectionState(state, "");
    }

    public void renderConnectionState(ConnectionState state, String listenError) {
        this.isConnectedState = state.connected();
        PairingPayload payload = state.pairingPayload();
        this.lastPayload = payload;
        this.currentPairingCode = payload.pairingCode();
        pairingCodeLabel.setText("Eşleştirme Kodu: " + payload.pairingCode());
        if (btPairingCodeLabel != null) {
            btPairingCodeLabel.setText("Eşleştirme Kodu: " + payload.pairingCode());
        }
        String endpointText = "Yerel Adres: " + payload.host() + ":" + payload.port() + "  •  Cihaz: " + payload.deviceName();
        endpointLabel.setText(endpointText);
        endpointLabel.setToolTipText(endpointText);
        qrCodePanel.setSeed(payload.toQrUri());
        refreshBluetoothQrView();

        int modeIndex = state.mode() == ConnectionMode.QR_WIFI ? 0 : 1;
        modeSwitcher.setSelectedIndex(modeIndex, false);

        if (state.connected()) {
            boolean isBt = state.mode() == ConnectionMode.BLUETOOTH;
            headerTitleLabel.setText("Kontrol Merkezi");
            String sub = state.connectedDeviceName() + " · " + (isBt ? "Bluetooth" : "Wi-Fi") + " üzerinden AES-256-GCM şifreli";
            headerSubLabel.setText(sub);
            headerSubLabel.setToolTipText(sub);
            modeSwitcher.setVisible(false);

            if (heroDeviceLabel != null) {
                heroDeviceLabel.setText(state.connectedDeviceName());
            }
            if (heroTransportLabel != null) {
                heroTransportLabel.setText(isBt ? "Bluetooth" : "Wi-Fi");
            }
            if (heroScreenBtn != null) {
                heroScreenBtn.setEnabled(!isBt);
                heroScreenBtn.setToolTipText(isBt
                        ? "Ekran yansıtma yalnızca Wi-Fi bağlantısında kullanılabilir"
                        : "Telefon ekranını canlı H.264 olarak aç");
            }

            modeCards.show(modePanel, CARD_CONNECTED);
            statusDotLabel.setForeground(Theme.SUCCESS);
            String summary = "Bağlı: " + state.connectedDeviceName() + (isBt ? " (Bluetooth)" : " (Şifreli Wi-Fi)");
            statusSummaryLabel.setText(summary);
            statusSummaryLabel.setToolTipText(summary);
            statusSummaryLabel.setForeground(Theme.TEXT_PRIMARY);
        } else {
            headerTitleLabel.setText("Cihaz Bağlantısı");
            String sub = "Telefonu QR kod veya eşleştirme kodu ile aynı ağdan ya da Bluetooth ile bağlayın";
            headerSubLabel.setText(sub);
            headerSubLabel.setToolTipText(sub);
            modeSwitcher.setVisible(true);
            modeCards.show(modePanel, state.mode() == ConnectionMode.QR_WIFI ? CARD_QR : CARD_BT);
            updatePhoneMedia(false, false, "", "", "", "", 0L, 0L, "", false);
            boolean hasListenError = listenError != null && !listenError.isBlank();
            statusDotLabel.setForeground(hasListenError ? Theme.DANGER : Theme.WARNING);
            String summary = hasListenError
                    ? listenError
                    : ("Bağlantı bekleniyor (" + state.mode().getLabel() + ")");
            statusSummaryLabel.setText(summary);
            statusSummaryLabel.setToolTipText(summary);
            statusSummaryLabel.setForeground(hasListenError ? Theme.DANGER : Theme.TEXT_SECONDARY);
        }
        SwingUtilities.invokeLater(this::applyResponsiveLayout);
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
            mediaPlayerLabel.setText("Telefonda Çalan Medya · Boşta");
            mediaTitleLabel.setText("Telefonda şu an çalan medya yok");
            mediaSubtitleLabel.setText("Spotify, YouTube Music veya başka bir oynatıcı açıldığında burada görünür");
            mediaSeekRow.setVisible(false);
            mediaControlsPanel.setVisible(false);
            albumArtView.setArtwork(null);
            mediaCard.setAccentTint(null);
            return;
        }

        if (!artKeep) {
            BufferedImage artImg = decodeArtImage(artB64);
            albumArtView.setArtwork(artImg);
            mediaCard.setAccentTint(artImg != null ? extractSoftAccent(artImg) : Theme.ACCENT);
        }

        String safePlayer = (player == null || player.isBlank()) ? "Telefon" : player.trim();
        mediaBadgeDot.setForeground(playing ? Theme.SUCCESS : Theme.WARNING);
        mediaPlayerLabel.setText(safePlayer + "  ·  " + (playing ? "Çalıyor" : "Duraklatıldı"));
        String cleanTitle = (title == null || title.isBlank()) ? "Medya oynatılıyor" : title.trim();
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

                String appTag = (item.app() == null || item.app().isBlank()) ? "Telefon" : item.app();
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
                row.setToolTipText(cleanLine + " (kopyalamak için tıklayın)");

                textBox.add(meta);
                textBox.add(Box.createVerticalStrut(2));
                textBox.add(content);

                row.add(stripe, BorderLayout.WEST);
                row.add(textBox, BorderLayout.CENTER);

                String copyable = item.copyableText();
                row.addMouseListener(new MouseAdapter() {
                    @Override
                    public void mouseClicked(MouseEvent e) {
                        if (!copyable.isBlank()) {
                            onCopyText.accept(copyable);
                        }
                    }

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
            JLabel empty = new JLabel("Telefondan henüz bildirim gelmedi.");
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
            if (latestSnippetLabel != null) {
                latestSnippetLabel.setText("Son pano: Boş");
            }
            if (lastClipSourceBadge != null) {
                lastClipSourceBadge.setVisible(false);
            }
            if (lastClipTimeLabel != null) {
                lastClipTimeLabel.setText("");
            }
            if (lastClipBodyLabel != null) {
                lastClipBodyLabel.setText("Henüz senkronize edilen pano metni yok.");
                lastClipBodyLabel.setForeground(Theme.TEXT_MUTED);
            }
            if (lastClipCopyBtn != null) {
                lastClipCopyBtn.setVisible(false);
            }
            return;
        }
        String text = item.content().replace('\r', ' ').replace('\n', ' ').trim();
        if (latestSnippetLabel != null) {
            latestSnippetLabel.setText("Son pano (" + item.source().getLabel() + "): " + truncate(text, 22));
            latestSnippetLabel.setToolTipText(item.content());
        }

        if (lastClipSourceBadge != null && lastClipSourceLabel != null) {
            boolean isDesktop = item.source() == ClipboardItem.Source.DESKTOP;
            lastClipSourceBadge.setBackground(isDesktop ? Theme.DESKTOP_BADGE_BG : Theme.PHONE_BADGE_BG);
            lastClipSourceLabel.setForeground(isDesktop ? Theme.DESKTOP_BADGE_FG : Theme.PHONE_BADGE_FG);
            lastClipSourceLabel.setText(item.source().getLabel());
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

    private static final class TileIconBadge extends JComponent {
        private final TileKind kind;
        private final Color accent;

        TileIconBadge(TileKind kind, Color accent) {
            this.kind = kind;
            this.accent = accent;
            setPreferredSize(new Dimension(28, 28));
            setMinimumSize(new Dimension(28, 28));
            setMaximumSize(new Dimension(28, 28));
            setOpaque(false);
        }

        @Override
        protected void paintComponent(Graphics g) {
            Graphics2D g2 = (Graphics2D) g.create();
            g2.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
            g2.setRenderingHint(RenderingHints.KEY_STROKE_CONTROL, RenderingHints.VALUE_STROKE_PURE);
            int w = getWidth();
            int h = getHeight();
            g2.setColor(new Color(accent.getRed(), accent.getGreen(), accent.getBlue(), 38));
            g2.fillRoundRect(0, 0, w, h, 9, 9);
            g2.setColor(new Color(accent.getRed(), accent.getGreen(), accent.getBlue(), 85));
            g2.setStroke(new BasicStroke(1f));
            g2.drawRoundRect(0, 0, w - 1, h - 1, 9, 9);

            BrandIcons.Kind bk = switch (kind) {
                case SCREEN -> BrandIcons.Kind.SCREEN;
                case MOUSE -> BrandIcons.Kind.MOUSE;
                case GAMEPAD -> BrandIcons.Kind.GAMEPAD;
                case FILES -> BrandIcons.Kind.FILES;
                case CLIPBOARD -> BrandIcons.Kind.CLIPBOARD;
                case NOTIFICATIONS -> BrandIcons.Kind.NOTIFICATIONS;
            };
            Graphics2D iconG = (Graphics2D) g2.create();
            iconG.translate(w / 2.0, h / 2.0);
            float sc = Math.min(w, h) / 31.0f;
            iconG.scale(sc, sc);
            BrandIcons.draw(iconG, bk, Color.WHITE, accent, true);
            iconG.dispose();
            g2.dispose();
        }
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
            RoundRectangle2D.Float shape = new RoundRectangle2D.Float(0.5f, 0.5f, w - 1f, h - 1f, 20f, 20f);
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
                g2.setPaint(new GradientPaint(0, yOff, new Color(28, 32, 46), size, yOff + size, new Color(18, 19, 24)));
                g2.fill(clip);
                g2.setColor(Theme.TEXT_MUTED);
                g2.setStroke(new BasicStroke(2.2f, BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND));
                int cx = size / 2;
                int cy = yOff + size / 2;
                g2.drawLine(cx - 5, cy + 8, cx - 5, cy - 9);
                g2.drawLine(cx - 5, cy - 9, cx + 9, cy - 12);
                g2.drawLine(cx + 9, cy - 12, cx + 9, cy + 5);
                g2.fillOval(cx - 12, cy + 4, 9, 7);
                g2.fillOval(cx + 2, cy + 1, 9, 7);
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
            g2.setColor(Color.WHITE);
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
