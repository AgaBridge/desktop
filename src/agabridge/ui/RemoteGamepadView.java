package agabridge.ui;

import agabridge.service.RemoteGamepadService;
import agabridge.service.RemoteGamepadService.DriverMode;
import agabridge.service.RemoteGamepadService.GamepadSnapshot;
import agabridge.service.SyncTransport;
import agabridge.service.WindowsGamepadDriverInstaller;
import agabridge.service.WindowsGamepadDriverInstaller.InstallTarget;
import java.awt.BasicStroke;
import java.awt.BorderLayout;
import java.awt.Color;
import java.awt.Component;
import java.awt.Dimension;
import java.awt.FlowLayout;
import java.awt.Font;
import java.awt.Graphics;
import java.awt.Graphics2D;
import java.awt.Insets;
import java.awt.RenderingHints;
import java.util.EnumMap;
import java.util.Locale;
import java.util.Map;
import java.util.function.Consumer;
import javax.swing.Box;
import javax.swing.BoxLayout;
import javax.swing.JComponent;
import javax.swing.JLabel;
import javax.swing.JPanel;
import javax.swing.SwingUtilities;
import javax.swing.border.EmptyBorder;

/**
 * Oyun Kolu (Gamepad) sekmesi: sanal Xbox 360 kol iznini, olu bolgeyi ve canli giris onizlemesini yonetir.
 */
public class RemoteGamepadView extends JPanel {
    private final RemoteGamepadService gamepadService;
    private final SyncTransport transport;
    private final Consumer<String> feedbackConsumer;
    private final Consumer<Boolean> onLatencyToggleChanged;

    private ToggleSwitch controlToggle;
    private ToggleSwitch latencyToggle;
    private RoundedPanel stateBadge;
    private JLabel stateBadgeLabel;
    private JLabel backendLabel;
    private StyledButton installDriverBtn;
    private StyledButton downloadDriverBtn;
    private WrapLabel modeHintLabel;
    private JLabel deadzoneValueLabel;
    private JLabel latencyInfoLabel;
    private GamepadPreviewCanvas previewCanvas;
    private final Map<DriverMode, StyledButton> modeButtons = new EnumMap<>(DriverMode.class);
    private boolean driverInstalling = false;

    private static String displayDriver(String name) {
        if (!Lang.english()) return name;
        return name.replace("Otomatik: ", "Automatic: ")
                .replace("Klavye & Fare Modu", "Keyboard & mouse").replace("Sürücüsüz", "Driverless")
                .replace(" + Fare", " + mouse").replace("Sanal Xbox 360 Kolu", "Virtual Xbox 360")
                .replace("Sanal Xbox", "Virtual Xbox").replace("Genel HID", "Generic HID")
                .replace("yalnızca Windows içindir", "requires Windows").replace("hazır", "ready")
                .replace("bulunamadı", "not found").replace("kurulu değil", "not installed")
                .replace("sürücüsü kullanılamıyor", "driver unavailable");
    }

    public RemoteGamepadView(
            RemoteGamepadService gamepadService,
            SyncTransport transport,
            boolean initialShowLatency,
            Consumer<Boolean> onLatencyToggleChanged,
            Consumer<String> feedbackConsumer
    ) {
        this.gamepadService = gamepadService;
        this.transport = transport;
        this.onLatencyToggleChanged = onLatencyToggleChanged;
        this.feedbackConsumer = feedbackConsumer;

        setOpaque(false);
        setLayout(new BorderLayout(0, 0));
        setBorder(new EmptyBorder(4, 22, 20, 22));
        JPanel control = Karo.stack(Karo.hero(Lang.text("Oyun kolu", "Gamepad"), Lang.text("Telefonla oyna", "Play with your phone"), "game"), buildControlCard());
        JPanel display = Karo.stack(buildTuningCard(initialShowLatency), buildPreviewCard());
        add(Karo.columns(control, display, .43, 860));
        refreshStateLabels();
    }

    private JPanel buildControlCard() {
        RoundedPanel card = new RoundedPanel(18, Theme.BG_CARD, Theme.BORDER);
        card.setLayout(new BoxLayout(card, BoxLayout.Y_AXIS));
        card.setBorder(new EmptyBorder(20, 20, 20, 20));
        card.setAlignmentX(Component.LEFT_ALIGNMENT);

        JPanel headerRow = Karo.compactRow(new BorderLayout(12, 0));
        headerRow.setOpaque(false);
        headerRow.setAlignmentX(Component.LEFT_ALIGNMENT);

        JPanel titleGroup = new JPanel(new FlowLayout(FlowLayout.LEFT, 8, 2));
        titleGroup.setOpaque(false);
        titleGroup.setMinimumSize(new Dimension(0, 0));

        JLabel title = new JLabel(Lang.text("Kumanda", "Controller"));
        title.setFont(Theme.FONT_SECTION);
        title.setForeground(Theme.TEXT_PRIMARY);

        stateBadge = new RoundedPanel(12, Theme.WARNING_BG, Theme.WARNING, new FlowLayout(FlowLayout.CENTER, 8, 3));
        stateBadgeLabel = new JLabel(Lang.text("Kapalı", "Off"));
        stateBadgeLabel.setFont(Theme.FONT_SMALL);
        stateBadgeLabel.setForeground(Theme.WARNING);
        stateBadge.add(stateBadgeLabel);

        titleGroup.add(title);
        titleGroup.add(stateBadge);

        controlToggle = new ToggleSwitch(false, this::handleToggleChanged);

        headerRow.add(titleGroup, BorderLayout.CENTER);
        headerRow.add(centerVertically(controlToggle), BorderLayout.EAST);

        WrapLabel desc = new WrapLabel(
                Lang.text("Telefonun oyunlara nasıl giriş göndereceğini seç.", "Choose how your phone controls games."),
                Theme.FONT_BODY,
                Theme.TEXT_SECONDARY
        );

        JPanel modeRow = new JPanel(new java.awt.GridLayout(0, 2, 8, 8));
        modeRow.setOpaque(false);
        modeRow.setAlignmentX(Component.LEFT_ALIGNMENT);
        for (DriverMode mode : DriverMode.values()) {
            StyledButton btn = new StyledButton(
                    switch (mode) {
                        case AUTO -> Lang.text("Otomatik", "Automatic");
                        case VJOY -> "vJoy";
                        case XBOX_DRIVER -> "Xbox 360";
                        case KEYBOARD_MOUSE -> Lang.text("Klavye ve fare", "Keyboard and mouse");
                    },
                    Theme.BG_INPUT,
                    Theme.BG_CARD_ALT,
                    Theme.TEXT_SECONDARY,
                    12,
                    Theme.FONT_SMALL,
                    Theme.BORDER_SUBTLE
            );
            btn.setToolTipText(Lang.text(mode.getLabel(), switch (mode) {
                case AUTO -> "Automatic";
                case VJOY -> "Generic joystick (vJoy)";
                case XBOX_DRIVER -> mode.getLabel();
                case KEYBOARD_MOUSE -> "Keyboard & mouse (driverless)";
            }));
            btn.setMinHeight(40);
            btn.setMargin(new Insets(4, 10, 4, 10));
            btn.addActionListener(e -> handleModeSelected(mode));
            modeButtons.put(mode, btn);
            modeRow.add(btn);
        }

        modeHintLabel = new WrapLabel(" ", Theme.FONT_BODY, Theme.TEXT_SECONDARY);

        JPanel metaRow = Karo.compactRow(new BorderLayout(10, 10));
        metaRow.setOpaque(false);
        metaRow.setAlignmentX(Component.LEFT_ALIGNMENT);

        JPanel backendGroup = new JPanel(new BorderLayout(8, 0));
        backendGroup.setOpaque(false);
        backendGroup.setMinimumSize(new Dimension(0, 0));

        backendLabel = new JLabel(Lang.text("Sürücü: ", "Driver: ") + gamepadService.getBackendLabel());
        backendLabel.setFont(Theme.FONT_SMALL);
        backendLabel.setForeground(Theme.TEXT_MUTED);
        backendLabel.setMinimumSize(new Dimension(0, 0));

        JPanel driverBtns = new JPanel(new FlowLayout(FlowLayout.LEFT, 6, 0));
        driverBtns.setOpaque(false);

        installDriverBtn = new StyledButton(
                Lang.text("Kur", "Install"),
                Theme.ACCENT,
                Theme.ACCENT_HOVER,
                Theme.PILL_ACTIVE_FG,
                10,
                Theme.FONT_SMALL,
                Theme.ACCENT
        );
        installDriverBtn.setMinHeight(22);
        installDriverBtn.setMargin(new Insets(2, 10, 2, 10));
        installDriverBtn.addActionListener(e -> handleInstallDriverClicked());
        installDriverBtn.setVisible(false);

        downloadDriverBtn = new StyledButton(
                Lang.text("İndir", "Download"),
                Theme.BG_INPUT,
                Theme.BG_CARD_ALT,
                Theme.TEXT_SECONDARY,
                10,
                Theme.FONT_SMALL,
                Theme.BORDER_SUBTLE
        );
        downloadDriverBtn.setMinHeight(22);
        downloadDriverBtn.setMargin(new Insets(2, 10, 2, 10));
        downloadDriverBtn.addActionListener(e -> handleDownloadDriverClicked());
        downloadDriverBtn.setVisible(false);

        driverBtns.add(installDriverBtn);
        driverBtns.add(downloadDriverBtn);

        backendGroup.add(backendLabel, BorderLayout.CENTER);
        backendGroup.add(driverBtns, BorderLayout.EAST);

        latencyInfoLabel = new JLabel(Lang.text("Gecikme  ·  --", "Latency  ·  --"));
        latencyInfoLabel.setFont(Theme.FONT_SMALL);
        latencyInfoLabel.setForeground(Theme.TEXT_SECONDARY);

        metaRow.add(backendGroup, BorderLayout.CENTER);
        metaRow.add(latencyInfoLabel, BorderLayout.SOUTH);

        card.add(headerRow);
        card.add(Box.createVerticalStrut(16));
        card.add(desc);
        card.add(Box.createVerticalStrut(16));
        card.add(modeRow);
        card.add(Box.createVerticalStrut(16));
        card.add(modeHintLabel);
        card.add(Box.createVerticalStrut(16));
        card.add(metaRow);
        return card;
    }

    private static JPanel centerVertically(Component comp) {
        JPanel p = new JPanel(new java.awt.GridBagLayout());
        p.setOpaque(false);
        p.add(comp);
        return p;
    }

    private JPanel buildTuningCard(boolean initialShowLatency) {
        RoundedPanel card = new RoundedPanel(18, Theme.BG_CARD, Theme.BORDER);
        card.setLayout(new BoxLayout(card, BoxLayout.Y_AXIS));
        card.setBorder(new EmptyBorder(20, 20, 20, 20));
        card.setAlignmentX(Component.LEFT_ALIGNMENT);

        JLabel title = new JLabel(Lang.text("Hassasiyet ve gecikme", "Sensitivity and latency"));
        title.setFont(Theme.FONT_SECTION);
        title.setForeground(Theme.TEXT_PRIMARY);
        title.setAlignmentX(Component.LEFT_ALIGNMENT);

        int initialDz = gamepadService.getDeadzonePercent();
        deadzoneValueLabel = new JLabel("%" + initialDz);
        deadzoneValueLabel.setFont(Theme.FONT_MONO);
        deadzoneValueLabel.setForeground(Theme.TEXT_PRIMARY);
        deadzoneValueLabel.setPreferredSize(new Dimension(48, 22));

        KaroSlider dzSlider = new KaroSlider(0, 25, initialDz, val -> {
            gamepadService.setDeadzonePercent(val);
            deadzoneValueLabel.setText("%" + val);
        });

        latencyToggle = new ToggleSwitch(initialShowLatency, enabled -> {
            if (onLatencyToggleChanged != null) {
                onLatencyToggleChanged.accept(enabled);
            }
        });

        card.add(title);
        card.add(Box.createVerticalStrut(12));
        card.add(sliderRow(Lang.text("Ölü bölge", "Dead zone"), dzSlider, deadzoneValueLabel));
        card.add(Box.createVerticalStrut(10));
        card.add(toggleRow(Lang.text("Ağ gecikmesini göster (ms)", "Show network latency (ms)"), latencyToggle));
        return card;
    }

    private JPanel buildPreviewCard() {
        RoundedPanel card = new RoundedPanel(20, Theme.BG_CARD, Theme.BORDER, new BorderLayout(0, 8));
        card.setBorder(new EmptyBorder(12, 18, 14, 18));
        card.setAlignmentX(Component.LEFT_ALIGNMENT);

        JLabel title = new JLabel(Lang.text("Canlı önizleme", "Live preview"));
        title.setFont(Theme.FONT_SECTION);
        title.setForeground(Theme.TEXT_PRIMARY);
        title.setMinimumSize(new Dimension(0, 0));

        previewCanvas = new GamepadPreviewCanvas();

        card.add(title, BorderLayout.NORTH);
        card.add(previewCanvas, BorderLayout.CENTER);
        return card;
    }

    private void handleModeSelected(DriverMode mode) {
        gamepadService.setDriverMode(
                mode,
                msg -> SwingUtilities.invokeLater(() -> {
                    refreshStateLabels();
                    if (feedbackConsumer != null) {
                        feedbackConsumer.accept(msg);
                    }
                }),
                snapshot -> SwingUtilities.invokeLater(() -> previewCanvas.setSnapshot(snapshot))
        );
        refreshStateLabels();
    }

    private void handleInstallDriverClicked() {
        InstallTarget target = gamepadService.getMissingWindowsInstallTarget();
        if (target == null || driverInstalling) {
            return;
        }
        driverInstalling = true;
        refreshStateLabels();
        backendLabel.setText(Lang.text("Sürücü: ", "Driver: ") + target.displayName() + Lang.text(" hazırlanıyor...", " is being prepared..."));

        WindowsGamepadDriverInstaller.installWithElevation(
                target,
                progress -> SwingUtilities.invokeLater(() -> {
                    backendLabel.setText(Lang.text("Sürücü: ", "Driver: ") + progress);
                    if (feedbackConsumer != null) {
                        feedbackConsumer.accept(progress);
                    }
                }),
                result -> SwingUtilities.invokeLater(() -> {
                    driverInstalling = false;
                    if (feedbackConsumer != null) {
                        feedbackConsumer.accept(result.message());
                    }
                    gamepadService.refreshDriverStatus(
                            statusMsg -> SwingUtilities.invokeLater(() -> {
                                refreshStateLabels();
                                if (result.success() && !result.rebootRecommended() && feedbackConsumer != null) {
                                    feedbackConsumer.accept(result.message() + " (" + gamepadService.getBackendLabel() + ")");
                                }
                            }),
                            snapshot -> SwingUtilities.invokeLater(() -> previewCanvas.setSnapshot(snapshot))
                    );
                    refreshStateLabels();
                })
        );
    }

    private void handleDownloadDriverClicked() {
        InstallTarget target = gamepadService.getMissingWindowsInstallTarget();
        if (target == null) {
            return;
        }
        boolean opened = WindowsGamepadDriverInstaller.openDownloadPage(target);
        if (feedbackConsumer != null) {
            feedbackConsumer.accept(opened
                    ? Lang.text("Tarayıcıda ", "Opened ") + target.displayName() + Lang.text(" indirme sayfası açıldı.", " download page in browser.")
                    : Lang.text("İndirme sayfası açılamadı: ", "Cannot open download page: ") + target.downloadPageUrl());
        }
    }

    private void handleToggleChanged(boolean enabled) {
        gamepadService.setEnabled(
                enabled,
                msg -> SwingUtilities.invokeLater(() -> {
                    refreshStateLabels();
                    if (feedbackConsumer != null) {
                        feedbackConsumer.accept(msg);
                    }
                }),
                snapshot -> SwingUtilities.invokeLater(() -> previewCanvas.setSnapshot(snapshot))
        );
        transport.sendGamepadState(enabled);
        refreshStateLabels();
        if (feedbackConsumer != null) {
            feedbackConsumer.accept(enabled
                    ? Lang.text("Telefondan oyun kolu kontrolü açıldı.", "Phone gamepad enabled.")
                    : Lang.text("Telefondan oyun kolu kontrolü kapatıldı.", "Phone gamepad disabled."));
        }
    }

    public void setControlEnabledFromSystem(boolean enabled) {
        if (controlToggle.isSelected() != enabled) {
            controlToggle.setSelected(enabled, false);
        }
        gamepadService.setEnabled(
                enabled,
                null,
                snapshot -> SwingUtilities.invokeLater(() -> previewCanvas.setSnapshot(snapshot))
        );
        refreshStateLabels();
    }

    public void setShowLatency(boolean show) {
        if (latencyToggle.isSelected() != show) {
            latencyToggle.setSelected(show, false);
        }
        if (!show) {
            latencyInfoLabel.setText(Lang.text("Gecikme  ·  Kapalı", "Latency  ·  Off"));
            latencyInfoLabel.setForeground(Theme.TEXT_MUTED);
        }
    }

    public void updateLatency(double rttMs, boolean active) {
        if (!active) {
            latencyInfoLabel.setText(Lang.text("Gecikme  ·  Kapalı", "Latency  ·  Off"));
            latencyInfoLabel.setForeground(Theme.TEXT_MUTED);
            return;
        }
        if (rttMs < 0) {
            latencyInfoLabel.setText(Lang.text("Gecikme  ·  --", "Latency  ·  --"));
            latencyInfoLabel.setForeground(Theme.TEXT_SECONDARY);
        } else {
            latencyInfoLabel.setText(String.format(Locale.US, Lang.text("Gecikme  ·  %.1f ms", "Latency  ·  %.1f ms"), rttMs));
            latencyInfoLabel.setForeground(rttMs <= 15.0 ? Theme.SUCCESS : (rttMs <= 45.0 ? Theme.WARNING : Theme.DANGER));
        }
    }

    public void updateSnapshot(GamepadSnapshot snapshot) {
        previewCanvas.setSnapshot(snapshot);
    }

    void refreshStateLabels() {
        boolean active = controlToggle.isSelected();
        if (active) {
            stateBadge.setBackground(Theme.SUCCESS_BG);
            stateBadge.setBorderColor(Theme.SUCCESS);
            stateBadgeLabel.setForeground(Theme.SUCCESS);
            stateBadgeLabel.setText(Lang.text("Açık", "On"));
        } else {
            stateBadge.setBackground(Theme.WARNING_BG);
            stateBadge.setBorderColor(Theme.WARNING);
            stateBadgeLabel.setForeground(Theme.WARNING);
            stateBadgeLabel.setText(Lang.text("Kapalı", "Off"));
        }
        String label = gamepadService.getBackendLabel();
        if (!driverInstalling) {
            backendLabel.setText(Lang.text("Sürücü: ", "Driver: ") + displayDriver(label));
        }
        InstallTarget missingTarget = gamepadService.getMissingWindowsInstallTarget();
        boolean showActions = missingTarget != null;
        installDriverBtn.setVisible(showActions);
        downloadDriverBtn.setVisible(showActions);
        if (showActions) {
            installDriverBtn.setEnabled(!driverInstalling);
            installDriverBtn.setText(driverInstalling ? Lang.text("Kuruluyor...", "Installing...") : Lang.text("Kur", "Install"));
            installDriverBtn.setToolTipText(Lang.text("Yönetici izni ile ", "Use administrator rights to install ") + missingTarget.displayName() + Lang.text(" sürücüsünü indirip kurar", " driver"));
            downloadDriverBtn.setToolTipText(missingTarget.displayName() + Lang.text(" resmi indirme sayfasını tarayıcıda açar", " opens the official download page"));
        }
        DriverMode selectedMode = gamepadService.getDriverMode();
        for (Map.Entry<DriverMode, StyledButton> entry : modeButtons.entrySet()) {
            boolean chosen = entry.getKey() == selectedMode;
            entry.getValue().setColors(
                    chosen ? Theme.ACCENT : Theme.BG_INPUT,
                    chosen ? Theme.ACCENT_HOVER : Theme.BG_CARD_ALT,
                    chosen ? Theme.PILL_ACTIVE_FG : Theme.TEXT_SECONDARY
            );
        }
        if (selectedMode == DriverMode.KEYBOARD_MOUSE || label.contains("Klavye & Fare")) {
            modeHintLabel.setText(Lang.text("Sol çubuk  ·  WASD      Sağ çubuk  ·  Fare\nRT / LT  ·  Sol / sağ tık      L3  ·  Shift\nA  ·  Boşluk      B  ·  Ctrl      X  ·  E      Y  ·  R", "Left stick  ·  WASD      Right stick  ·  Mouse\nRT / LT  ·  Left / right click      L3  ·  Shift\nA  ·  Space      B  ·  Ctrl      X  ·  E      Y  ·  R"));
        } else if (selectedMode == DriverMode.VJOY) {
            modeHintLabel.setText(Lang.text("Windows'ta vJoy sürücüsü (vJoyInterface.dll) kurulu olmalıdır; genel HID Joystick olarak çalışır.", "Requires vJoy on Windows (vJoyInterface.dll). Works as a generic HID joystick."));
        } else if (selectedMode == DriverMode.XBOX_DRIVER) {
            modeHintLabel.setText(Lang.text("Linux'ta /dev/uinput, Windows'ta ViGEmBus sürücüsü ile gerçek Xbox 360 kolu açar.", "Uses /dev/uinput on Linux or ViGEmBus on Windows to emulate an Xbox 360 controller."));
        } else {
            modeHintLabel.setText(Lang.text("Otomatik mod: Varsa sanal kontrolcü sürücüsünü kullanır, yoksa Klavye & Fare (WASD) moduna düşer.", "Automatic mode uses a virtual controller when available, otherwise keyboard and mouse (WASD)."));
        }
        backendLabel.setToolTipText(Lang.text("Sürücü: ", "Driver: ") + displayDriver(label));
    }

    private JPanel sliderRow(String labelText, KaroSlider slider, JLabel valueLabel) {
        JPanel row = new JPanel(new BorderLayout(12, 0));
        row.setOpaque(false);
        row.setAlignmentX(Component.LEFT_ALIGNMENT);

        WrapLabel label = new WrapLabel(labelText, Theme.FONT_BODY, Theme.TEXT_SECONDARY);

        row.add(label, BorderLayout.CENTER);
        valueLabel.setForeground(Theme.ACCENT);
        row.add(valueLabel, BorderLayout.EAST);
        row.add(slider, BorderLayout.SOUTH);
        return row;
    }

    private JPanel toggleRow(String labelText, ToggleSwitch toggle) {
        JPanel row = new JPanel(new BorderLayout(12, 0));
        row.setOpaque(false);
        row.setAlignmentX(Component.LEFT_ALIGNMENT);

        WrapLabel label = new WrapLabel(labelText, Theme.FONT_BODY, Theme.TEXT_SECONDARY);

        row.add(label, BorderLayout.CENTER);
        row.add(centerVertically(toggle), BorderLayout.EAST);
        return row;
    }

    private static final class GamepadPreviewCanvas extends JComponent {
        private GamepadSnapshot snapshot = GamepadSnapshot.empty();

        GamepadPreviewCanvas() {
            setPreferredSize(new Dimension(520, 235));
            setMinimumSize(new Dimension(240, 165));
        }

        void setSnapshot(GamepadSnapshot snapshot) {
            this.snapshot = snapshot == null ? GamepadSnapshot.empty() : snapshot;
            repaint();
        }

        @Override
        protected void paintComponent(Graphics g) {
            Graphics2D g2 = (Graphics2D) g.create();
            g2.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);

            int availW = getWidth();
            int availH = getHeight();
            double targetAspect = 2.08;
            int pw = availW - 8;
            int ph = (int) Math.round(pw / targetAspect);
            if (ph > availH - 8) {
                ph = availH - 8;
                pw = (int) Math.round(ph * targetAspect);
            }
            int px = (availW - pw) / 2;
            int py = (availH - ph) / 2;

            // Telefon govdesi ve ekrani
            g2.setColor(Theme.BG_SHELL);
            g2.fillRoundRect(px, py, pw, ph, 56, 56);
            g2.setColor(Theme.BORDER);
            g2.setStroke(new BasicStroke(1.6f));
            g2.drawRoundRect(px, py, pw - 1, ph - 1, 56, 56);

            int minDim = Math.min(pw, ph);
            int stickR = (int) Math.round(Math.min(minDim * 0.24, pw * 0.11));
            int dpadR = (int) Math.round(Math.min(minDim * 0.21, pw * 0.095));
            int faceR = (int) Math.round(minDim * 0.095);

            // Ust tetik / omuzlar ve Back / Start (telefondaki normX/normY oranlari)
            int btnW = (int) Math.round(pw * 0.095);
            int btnH = (int) Math.round(ph * 0.12);
            drawTriggerPill(g2, px + (int) (pw * 0.10), py + (int) (ph * 0.12), btnW, btnH, "LT", snapshot.lt() / 255.0);
            drawPillButton(g2, px + (int) (pw * 0.22), py + (int) (ph * 0.12), (int) (btnW * 0.9), btnH, "LB", isPressed("LB"));
            drawPillButton(g2, px + (int) (pw * 0.78), py + (int) (ph * 0.12), (int) (btnW * 0.9), btnH, "RB", isPressed("RB"));
            drawTriggerPill(g2, px + (int) (pw * 0.90), py + (int) (ph * 0.12), btnW, btnH, "RT", snapshot.rt() / 255.0);

            int menuW = (int) Math.round(pw * 0.085);
            int menuH = (int) Math.round(ph * 0.105);
            drawPillButton(g2, px + (int) (pw * 0.43), py + (int) (ph * 0.12), menuW, menuH, "BACK", isPressed("BACK"));
            drawPillButton(g2, px + (int) (pw * 0.57), py + (int) (ph * 0.12), menuW, menuH, "START", isPressed("START"));

            // Sol Analog + D-Pad + Sag Analog
            drawStick(g2, px + (int) (pw * 0.15), py + (int) (ph * 0.48), stickR, snapshot.lx(), snapshot.ly(), "L", isPressed("L3"));
            drawDpad(g2, px + (int) (pw * 0.34), py + (int) (ph * 0.73), dpadR, snapshot.hx(), snapshot.hy());
            drawStick(g2, px + (int) (pw * 0.66), py + (int) (ph * 0.73), stickR, snapshot.rx(), snapshot.ry(), "R", isPressed("R3"));

            // Y / X / B / A elmas
            drawFaceBtn(g2, px + (int) (pw * 0.85), py + (int) (ph * 0.30), faceR, "Y", Theme.WARNING, isPressed("Y"));
            drawFaceBtn(g2, px + (int) (pw * 0.77), py + (int) (ph * 0.47), faceR, "X", new Color(0xb8a3ff), isPressed("X"));
            drawFaceBtn(g2, px + (int) (pw * 0.93), py + (int) (ph * 0.47), faceR, "B", Theme.DANGER, isPressed("B"));
            drawFaceBtn(g2, px + (int) (pw * 0.85), py + (int) (ph * 0.64), faceR, "A", Theme.SUCCESS, isPressed("A"));

            // L3 / R3
            int l3W = (int) Math.round(pw * 0.075);
            int l3H = (int) Math.round(ph * 0.10);
            drawPillButton(g2, px + (int) (pw * 0.15), py + (int) (ph * 0.88), l3W, l3H, "L3", isPressed("L3"));
            drawPillButton(g2, px + (int) (pw * 0.85), py + (int) (ph * 0.88), l3W, l3H, "R3", isPressed("R3"));

            g2.dispose();
        }

        private boolean isPressed(String btn) {
            return snapshot.pressedButtons().contains(btn);
        }

        private static void drawTriggerPill(Graphics2D g2, int cx, int cy, int w, int h, String label, double ratio) {
            int x = cx - w / 2;
            int y = cy - h / 2;
            g2.setColor(Theme.BG_CARD);
            g2.fillRoundRect(x, y, w, h, 12, 12);
            if (ratio > 0.01) {
                g2.setColor(Theme.ACCENT);
                g2.fillRoundRect(x, y, Math.max(8, (int) Math.round(w * ratio)), h, 12, 12);
            }
            g2.setColor(ratio > 0.01 ? Theme.ACCENT : Theme.BORDER);
            g2.drawRoundRect(x, y, w, h, 12, 12);
            g2.setColor(Theme.TEXT_PRIMARY);
            g2.setFont(Theme.uiFont(Font.BOLD, 11));
            int sw = g2.getFontMetrics().stringWidth(label);
            g2.drawString(label, cx - sw / 2, cy + 4);
        }

        private static void drawPillButton(Graphics2D g2, int cx, int cy, int w, int h, String label, boolean active) {
            int x = cx - w / 2;
            int y = cy - h / 2;
            g2.setColor(active ? Theme.ACCENT : Theme.BG_CARD);
            g2.fillRoundRect(x, y, w, h, 12, 12);
            g2.setColor(active ? Theme.ACCENT : Theme.BORDER);
            g2.drawRoundRect(x, y, w, h, 12, 12);
            g2.setColor(active ? Theme.PILL_ACTIVE_FG : Theme.TEXT_SECONDARY);
            g2.setFont(Theme.uiFont(Font.BOLD, 10));
            int sw = g2.getFontMetrics().stringWidth(label);
            g2.drawString(label, cx - sw / 2, cy + 4);
        }

        private static void drawStick(Graphics2D g2, int cx, int cy, int r, int ax, int ay, String label, boolean clickDown) {
            g2.setColor(Theme.BG_INPUT);
            g2.fillOval(cx - r, cy - r, r * 2, r * 2);
            g2.setColor(clickDown ? Theme.ACCENT : Theme.BORDER);
            g2.setStroke(new BasicStroke(1.5f));
            g2.drawOval(cx - r, cy - r, r * 2, r * 2);

            int knobR = Math.max(10, (int) Math.round(r * 0.44));
            int travel = Math.max(4, (int) Math.round(r - knobR * 0.65));
            int dx = (int) Math.round((ax / 32767.0) * travel);
            int dy = (int) Math.round((ay / 32767.0) * travel);
            g2.setColor((ax != 0 || ay != 0 || clickDown) ? Theme.ACCENT : Theme.BG_CARD_ALT);
            g2.fillOval(cx + dx - knobR, cy + dy - knobR, knobR * 2, knobR * 2);
            g2.setColor(Color.WHITE);
            g2.setFont(Theme.uiFont(Font.BOLD, 10));
            int sw = g2.getFontMetrics().stringWidth(label);
            g2.drawString(label, cx + dx - sw / 2, cy + dy + 4);
        }

        private static void drawDpad(Graphics2D g2, int cx, int cy, int r, int hx, int hy) {
            int arm = Math.max(8, (int) Math.round(r * 0.36));
            int gap = Math.max(5, (int) Math.round(arm * 0.7));
            drawDpadCell(g2, cx - arm, cy - r, arm * 2, r - gap, hy < 0);
            drawDpadCell(g2, cx - arm, cy + gap, arm * 2, r - gap, hy > 0);
            drawDpadCell(g2, cx - r, cy - arm, r - gap, arm * 2, hx < 0);
            drawDpadCell(g2, cx + gap, cy - arm, r - gap, arm * 2, hx > 0);
        }

        private static void drawDpadCell(Graphics2D g2, int x, int y, int w, int h, boolean active) {
            g2.setColor(active ? Theme.ACCENT : Theme.BG_CARD);
            g2.fillRoundRect(x, y, w, h, 8, 8);
            g2.setColor(Theme.BORDER);
            g2.drawRoundRect(x, y, w, h, 8, 8);
        }

        private static void drawFaceBtn(Graphics2D g2, int cx, int cy, int r, String label, Color accent, boolean active) {
            g2.setColor(active ? accent : Theme.BG_CARD);
            g2.fillOval(cx - r, cy - r, r * 2, r * 2);
            g2.setColor(active ? accent : new Color(accent.getRed(), accent.getGreen(), accent.getBlue(), 130));
            g2.drawOval(cx - r, cy - r, r * 2, r * 2);
            g2.setColor(active ? Theme.PILL_ACTIVE_FG : Theme.TEXT_PRIMARY);
            g2.setFont(Theme.uiFont(Font.BOLD, 11));
            int sw = g2.getFontMetrics().stringWidth(label);
            g2.drawString(label, cx - sw / 2, cy + 4);
        }
    }
}
