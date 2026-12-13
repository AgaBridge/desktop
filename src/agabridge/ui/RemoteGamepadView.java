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
import java.awt.Cursor;
import java.awt.Dimension;
import java.awt.FlowLayout;
import java.awt.Font;
import java.awt.Graphics;
import java.awt.Graphics2D;
import java.awt.Insets;
import java.awt.RenderingHints;
import java.awt.event.MouseAdapter;
import java.awt.event.MouseEvent;
import java.awt.event.MouseMotionAdapter;
import java.util.EnumMap;
import java.util.Locale;
import java.util.Map;
import java.util.function.Consumer;
import java.util.function.IntConsumer;
import javax.swing.Box;
import javax.swing.BoxLayout;
import javax.swing.JComponent;
import javax.swing.JLabel;
import javax.swing.JPanel;
import javax.swing.JScrollPane;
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
        setBorder(new EmptyBorder(16, 24, 16, 18));

        JPanel allStack = new JPanel();
        allStack.setOpaque(false);
        allStack.setLayout(new BoxLayout(allStack, BoxLayout.Y_AXIS));
        allStack.setBorder(new EmptyBorder(2, 0, 4, 6));
        allStack.add(buildControlCard());
        allStack.add(Box.createVerticalStrut(10));
        allStack.add(buildTuningCard(initialShowLatency));
        allStack.add(Box.createVerticalStrut(10));
        allStack.add(buildPreviewCard());

        ScrollablePanel wrap = new ScrollablePanel(new BorderLayout());
        wrap.add(allStack, BorderLayout.NORTH);

        JScrollPane scroll = new JScrollPane(wrap);
        scroll.setOpaque(false);
        scroll.getViewport().setOpaque(false);
        ModernScrollBarUI.styleScrollPane(scroll, false);

        add(scroll, BorderLayout.CENTER);
        refreshStateLabels();
    }

    private JPanel buildControlCard() {
        RoundedPanel card = new RoundedPanel(18, Theme.BG_CARD, Theme.BORDER);
        card.setLayout(new BoxLayout(card, BoxLayout.Y_AXIS));
        card.setBorder(new EmptyBorder(14, 18, 14, 18));
        card.setAlignmentX(Component.LEFT_ALIGNMENT);

        JPanel headerRow = new JPanel(new BorderLayout(12, 0));
        headerRow.setOpaque(false);
        headerRow.setAlignmentX(Component.LEFT_ALIGNMENT);

        JPanel titleGroup = new JPanel(new WrapLayout(FlowLayout.LEFT, 10, 2));
        titleGroup.setOpaque(false);
        titleGroup.setMinimumSize(new Dimension(0, 0));

        JLabel title = new JLabel("Telefondan Oyun Kolu (Gamepad)");
        title.setFont(Theme.FONT_SECTION);
        title.setForeground(Theme.TEXT_PRIMARY);

        stateBadge = new RoundedPanel(12, Theme.WARNING_BG, Theme.WARNING, new FlowLayout(FlowLayout.CENTER, 8, 3));
        stateBadgeLabel = new JLabel("Pasif");
        stateBadgeLabel.setFont(Theme.FONT_SMALL);
        stateBadgeLabel.setForeground(Theme.WARNING);
        stateBadge.add(stateBadgeLabel);

        titleGroup.add(title);
        titleGroup.add(stateBadge);

        controlToggle = new ToggleSwitch(false, this::handleToggleChanged);

        headerRow.add(titleGroup, BorderLayout.CENTER);
        headerRow.add(centerVertically(controlToggle), BorderLayout.EAST);

        WrapLabel desc = new WrapLabel(
                "Sürücülü modda gerçek kontrolcü (uinput / vJoy / ViGEm), sürücüsüz modda WASD + Fare olarak çalışır.",
                Theme.FONT_BODY,
                Theme.TEXT_SECONDARY
        );

        JPanel modeRow = new JPanel(new WrapLayout(FlowLayout.LEFT, 6, 6));
        modeRow.setOpaque(false);
        modeRow.setAlignmentX(Component.LEFT_ALIGNMENT);
        for (DriverMode mode : DriverMode.values()) {
            StyledButton btn = new StyledButton(
                    mode.getLabel(),
                    Theme.BG_INPUT,
                    Theme.BG_CARD_ALT,
                    Theme.TEXT_SECONDARY,
                    12,
                    Theme.FONT_SMALL,
                    Theme.BORDER_SUBTLE
            );
            btn.setMinHeight(26);
            btn.setMargin(new Insets(4, 10, 4, 10));
            btn.addActionListener(e -> handleModeSelected(mode));
            modeButtons.put(mode, btn);
            modeRow.add(btn);
        }

        modeHintLabel = new WrapLabel(" ", Theme.FONT_SMALL, Theme.TEXT_MUTED);

        JPanel metaRow = new JPanel(new BorderLayout(10, 4));
        metaRow.setOpaque(false);
        metaRow.setAlignmentX(Component.LEFT_ALIGNMENT);

        JPanel backendGroup = new JPanel(new BorderLayout(8, 0));
        backendGroup.setOpaque(false);
        backendGroup.setMinimumSize(new Dimension(0, 0));

        backendLabel = new JLabel("Sürücü: " + gamepadService.getBackendLabel());
        backendLabel.setFont(Theme.FONT_SMALL);
        backendLabel.setForeground(Theme.TEXT_MUTED);
        backendLabel.setMinimumSize(new Dimension(0, 0));

        JPanel driverBtns = new JPanel(new FlowLayout(FlowLayout.LEFT, 6, 0));
        driverBtns.setOpaque(false);

        installDriverBtn = new StyledButton(
                "Kur",
                Theme.ACCENT,
                Theme.ACCENT_HOVER,
                Color.WHITE,
                10,
                Theme.FONT_SMALL,
                Theme.ACCENT
        );
        installDriverBtn.setMinHeight(22);
        installDriverBtn.setMargin(new Insets(2, 10, 2, 10));
        installDriverBtn.addActionListener(e -> handleInstallDriverClicked());
        installDriverBtn.setVisible(false);

        downloadDriverBtn = new StyledButton(
                "İndir",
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

        latencyInfoLabel = new JLabel("Ağ Gecikmesi: --");
        latencyInfoLabel.setFont(Theme.FONT_SMALL);
        latencyInfoLabel.setForeground(Theme.TEXT_SECONDARY);

        metaRow.add(backendGroup, BorderLayout.CENTER);
        metaRow.add(centerVertically(latencyInfoLabel), BorderLayout.EAST);

        card.add(headerRow);
        card.add(Box.createVerticalStrut(8));
        card.add(desc);
        card.add(Box.createVerticalStrut(8));
        card.add(modeRow);
        card.add(Box.createVerticalStrut(6));
        card.add(modeHintLabel);
        card.add(Box.createVerticalStrut(6));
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
        card.setBorder(new EmptyBorder(12, 18, 12, 18));
        card.setAlignmentX(Component.LEFT_ALIGNMENT);

        JLabel title = new JLabel("Kol ve Gecikme Ayarları");
        title.setFont(Theme.FONT_SECTION);
        title.setForeground(Theme.TEXT_PRIMARY);
        title.setAlignmentX(Component.LEFT_ALIGNMENT);

        int initialDz = gamepadService.getDeadzonePercent();
        deadzoneValueLabel = new JLabel("%" + initialDz);
        deadzoneValueLabel.setFont(Theme.FONT_MONO);
        deadzoneValueLabel.setForeground(Theme.TEXT_PRIMARY);
        deadzoneValueLabel.setPreferredSize(new Dimension(48, 22));

        DarkSlider dzSlider = new DarkSlider(0, 25, initialDz, val -> {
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
        card.add(sliderRow("Analog Ölü Bölge (Deadzone)", dzSlider, deadzoneValueLabel));
        card.add(Box.createVerticalStrut(10));
        card.add(toggleRow("Canlı ağ gecikmesini (ms) ölç ve göster", latencyToggle));
        return card;
    }

    private JPanel buildPreviewCard() {
        RoundedPanel card = new RoundedPanel(20, Theme.BG_CARD, Theme.BORDER, new BorderLayout(0, 8));
        card.setBorder(new EmptyBorder(12, 18, 14, 18));
        card.setAlignmentX(Component.LEFT_ALIGNMENT);

        JLabel title = new JLabel("Canlı Giriş Önizlemesi (Telefon Oranı)");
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
        backendLabel.setText("Sürücü: " + target.displayName() + " hazırlanıyor...");

        WindowsGamepadDriverInstaller.installWithElevation(
                target,
                progress -> SwingUtilities.invokeLater(() -> {
                    backendLabel.setText("Sürücü: " + progress);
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
                    ? "Tarayıcıda " + target.displayName() + " indirme sayfası açıldı."
                    : "İndirme sayfası açılamadı: " + target.downloadPageUrl());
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
                    ? "Telefondan oyun kolu kontrolü açıldı."
                    : "Telefondan oyun kolu kontrolü kapatıldı.");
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
            latencyInfoLabel.setText("Ağ Gecikmesi: Kapalı");
            latencyInfoLabel.setForeground(Theme.TEXT_MUTED);
        }
    }

    public void updateLatency(double rttMs, boolean active) {
        if (!active) {
            latencyInfoLabel.setText("Ağ Gecikmesi: Kapalı");
            latencyInfoLabel.setForeground(Theme.TEXT_MUTED);
            return;
        }
        if (rttMs < 0) {
            latencyInfoLabel.setText("Ağ Gecikmesi: --");
            latencyInfoLabel.setForeground(Theme.TEXT_SECONDARY);
        } else {
            latencyInfoLabel.setText(String.format(Locale.US, "Ağ Gecikmesi: %.1f ms", rttMs));
            latencyInfoLabel.setForeground(rttMs <= 15.0 ? Theme.SUCCESS : (rttMs <= 45.0 ? Theme.WARNING : Theme.DANGER));
        }
    }

    public void updateSnapshot(GamepadSnapshot snapshot) {
        previewCanvas.setSnapshot(snapshot);
    }

    private void refreshStateLabels() {
        boolean active = controlToggle.isSelected();
        if (active) {
            stateBadge.setBackground(Theme.SUCCESS_BG);
            stateBadge.setBorderColor(Theme.SUCCESS);
            stateBadgeLabel.setForeground(Theme.SUCCESS);
            stateBadgeLabel.setText("Aktif");
        } else {
            stateBadge.setBackground(Theme.WARNING_BG);
            stateBadge.setBorderColor(Theme.WARNING);
            stateBadgeLabel.setForeground(Theme.WARNING);
            stateBadgeLabel.setText("Pasif");
        }
        String label = gamepadService.getBackendLabel();
        if (!driverInstalling) {
            backendLabel.setText("Sürücü: " + label);
        }
        InstallTarget missingTarget = gamepadService.getMissingWindowsInstallTarget();
        boolean showActions = missingTarget != null;
        installDriverBtn.setVisible(showActions);
        downloadDriverBtn.setVisible(showActions);
        if (showActions) {
            installDriverBtn.setEnabled(!driverInstalling);
            installDriverBtn.setText(driverInstalling ? "Kuruluyor..." : "Kur");
            installDriverBtn.setToolTipText("Yönetici izni ile " + missingTarget.displayName() + " sürücüsünü indirip kurar");
            downloadDriverBtn.setToolTipText(missingTarget.displayName() + " resmi indirme sayfasını tarayıcıda açar");
        }
        DriverMode selectedMode = gamepadService.getDriverMode();
        for (Map.Entry<DriverMode, StyledButton> entry : modeButtons.entrySet()) {
            boolean chosen = entry.getKey() == selectedMode;
            entry.getValue().setColors(
                    chosen ? Theme.ACCENT : Theme.BG_INPUT,
                    chosen ? Theme.ACCENT_HOVER : Theme.BG_CARD_ALT,
                    chosen ? Color.WHITE : Theme.TEXT_SECONDARY
            );
        }
        if (selectedMode == DriverMode.KEYBOARD_MOUSE || label.contains("Klavye & Fare")) {
            modeHintLabel.setText("Sürücüsüz Eşleme: Sol=WASD • Sağ/Kamera=Fare • RT/LT=Sol/Sağ Tık • A=Space • B=Ctrl • X=E • Y=R • L3=Shift");
        } else if (selectedMode == DriverMode.VJOY) {
            modeHintLabel.setText("Windows'ta vJoy sürücüsü (vJoyInterface.dll) kurulu olmalıdır; genel HID Joystick olarak çalışır.");
        } else if (selectedMode == DriverMode.XBOX_DRIVER) {
            modeHintLabel.setText("Linux'ta /dev/uinput, Windows'ta ViGEmBus sürücüsü ile gerçek Xbox 360 kolu açar.");
        } else {
            modeHintLabel.setText("Otomatik mod: Varsa sanal kontrolcü sürücüsünü kullanır, yoksa Klavye & Fare (WASD) moduna düşer.");
        }
        backendLabel.setToolTipText("Sürücü: " + label);
    }

    private JPanel sliderRow(String labelText, DarkSlider slider, JLabel valueLabel) {
        JPanel row = new JPanel(new BorderLayout(12, 0));
        row.setOpaque(false);
        row.setAlignmentX(Component.LEFT_ALIGNMENT);

        WrapLabel label = new WrapLabel(labelText, Theme.FONT_BODY, Theme.TEXT_SECONDARY);

        JPanel right = new JPanel(new FlowLayout(FlowLayout.RIGHT, 8, 0));
        right.setOpaque(false);
        right.add(slider);
        right.add(valueLabel);

        row.add(label, BorderLayout.CENTER);
        row.add(centerVertically(right), BorderLayout.EAST);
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
            g2.fillRoundRect(px, py, pw, ph, 26, 26);
            g2.setColor(Theme.BORDER);
            g2.setStroke(new BasicStroke(1.6f));
            g2.drawRoundRect(px, py, pw - 1, ph - 1, 26, 26);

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
            drawFaceBtn(g2, px + (int) (pw * 0.77), py + (int) (ph * 0.47), faceR, "X", Theme.ACCENT, isPressed("X"));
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
            g2.setColor(active ? Color.WHITE : Theme.TEXT_SECONDARY);
            g2.setFont(Theme.uiFont(Font.BOLD, 10));
            int sw = g2.getFontMetrics().stringWidth(label);
            g2.drawString(label, cx - sw / 2, cy + 4);
        }

        private static void drawStick(Graphics2D g2, int cx, int cy, int r, int ax, int ay, String label, boolean clickDown) {
            g2.setColor(new Color(20, 20, 24));
            g2.fillOval(cx - r, cy - r, r * 2, r * 2);
            g2.setColor(clickDown ? Theme.ACCENT : Theme.BORDER);
            g2.setStroke(new BasicStroke(1.5f));
            g2.drawOval(cx - r, cy - r, r * 2, r * 2);

            int knobR = Math.max(10, (int) Math.round(r * 0.44));
            int travel = Math.max(4, (int) Math.round(r - knobR * 0.65));
            int dx = (int) Math.round((ax / 32767.0) * travel);
            int dy = (int) Math.round((ay / 32767.0) * travel);
            g2.setColor((ax != 0 || ay != 0 || clickDown) ? Theme.ACCENT : new Color(39, 39, 48));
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
            g2.setColor(active ? Color.WHITE : Theme.TEXT_PRIMARY);
            g2.setFont(Theme.uiFont(Font.BOLD, 11));
            int sw = g2.getFontMetrics().stringWidth(label);
            g2.drawString(label, cx - sw / 2, cy + 4);
        }
    }

    private static final class DarkSlider extends JComponent {
        private final int min;
        private final int max;
        private int value;
        private final IntConsumer onChange;

        DarkSlider(int min, int max, int initial, IntConsumer onChange) {
            this.min = min;
            this.max = max;
            this.value = Math.max(min, Math.min(max, initial));
            this.onChange = onChange;

            setPreferredSize(new Dimension(175, 24));
            setMinimumSize(new Dimension(110, 24));
            setCursor(Cursor.getPredefinedCursor(Cursor.HAND_CURSOR));

            addMouseListener(new MouseAdapter() {
                @Override
                public void mousePressed(MouseEvent e) {
                    updateFromX(e.getX());
                }
            });
            addMouseMotionListener(new MouseMotionAdapter() {
                @Override
                public void mouseDragged(MouseEvent e) {
                    updateFromX(e.getX());
                }
            });
        }

        private void updateFromX(int x) {
            int pad = 9;
            int trackW = Math.max(1, getWidth() - pad * 2);
            double ratio = Math.max(0.0, Math.min(1.0, (x - pad) / (double) trackW));
            int next = min + (int) Math.round(ratio * (max - min));
            if (next != value) {
                value = next;
                repaint();
                if (onChange != null) {
                    onChange.accept(value);
                }
            }
        }

        @Override
        protected void paintComponent(Graphics g) {
            Graphics2D g2 = (Graphics2D) g.create();
            g2.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);

            int pad = 9;
            int w = getWidth();
            int cy = getHeight() / 2;
            int trackW = Math.max(1, w - pad * 2);
            double ratio = (value - min) / (double) (max - min);
            int thumbX = pad + (int) Math.round(ratio * trackW);

            g2.setColor(Theme.BG_CARD_ALT);
            g2.fillRoundRect(pad, cy - 3, trackW, 6, 6, 6);

            g2.setColor(Theme.ACCENT);
            g2.fillRoundRect(pad, cy - 3, Math.max(6, thumbX - pad), 6, 6, 6);

            g2.setColor(Theme.TEXT_PRIMARY);
            g2.fillOval(thumbX - 7, cy - 7, 14, 14);

            g2.dispose();
        }
    }
}
