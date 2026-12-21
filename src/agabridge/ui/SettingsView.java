package agabridge.ui;

import agabridge.model.AppSettings;
import agabridge.model.ConnectionMode;
import agabridge.service.ServiceInstaller;
import agabridge.service.SettingsStore;
import java.awt.BorderLayout;
import java.awt.Component;
import java.awt.Dimension;
import java.awt.FlowLayout;
import java.awt.GridBagLayout;
import java.awt.Insets;
import java.util.List;
import java.util.function.Consumer;
import javax.swing.BorderFactory;
import javax.swing.Box;
import javax.swing.BoxLayout;
import javax.swing.JLabel;
import javax.swing.JPanel;
import javax.swing.JTextField;
import javax.swing.SwingUtilities;
import javax.swing.border.EmptyBorder;

/**
 * Ayarlar ekrani: kalici kullanici tercihlerini yukler ve kaydeder.
 */
public class SettingsView extends JPanel {
    private final Consumer<AppSettings> onSaveSettings;
    private final Consumer<String> feedbackConsumer;
    private final Runnable onAccentChanged;

    private ToggleSwitch autoSyncToggle;
    private ToggleSwitch notifyToggle;
    private ToggleSwitch forwardDesktopNotifsToggle;
    private ToggleSwitch minimizedToggle;
    private ToggleSwitch latencyToggle;
    private SegmentedControl modeControl;
    private ConnectionMode selectedMode = ConnectionMode.QR_WIFI;
    private JTextField deviceNameField;
    private JTextField portField;
    private JTextField maxHistoryField;
    private JLabel serviceStatusLabel;
    private JLabel firewallStatusLabel;
    private AppSettings lastApplied = AppSettings.defaults();



    public SettingsView(AppSettings initialSettings, Consumer<AppSettings> onSaveSettings) {
        this(initialSettings, onSaveSettings, null);
    }

    public SettingsView(
            AppSettings initialSettings,
            Consumer<AppSettings> onSaveSettings,
            Consumer<String> feedbackConsumer
    ) {
        this(initialSettings, onSaveSettings, feedbackConsumer, () -> {});
    }

    SettingsView(
            AppSettings initialSettings,
            Consumer<AppSettings> onSaveSettings,
            Consumer<String> feedbackConsumer,
            Runnable onAccentChanged
    ) {
        this.onSaveSettings = onSaveSettings;
        this.feedbackConsumer = feedbackConsumer;
        this.onAccentChanged = onAccentChanged;

        setOpaque(false);
        setLayout(new BorderLayout(0, 0));
        setBorder(new EmptyBorder(4, 22, 20, 22));
        JPanel preferences = Karo.stack(Karo.hero("Ayarlar", "Bu bilgisayar", "tune"), buildSyncSection());
        JPanel network = Karo.stack(buildNetworkSection(), buildColors(), buildSaveBar());
        add(Karo.columns(preferences, network, .48, 840));
        applySettings(initialSettings);
    }

    private JPanel buildColors() {
        JPanel box = Karo.card(new BorderLayout(0, 12));
        box.add(Karo.label("Vurgu rengi", Theme.FONT_SECTION, Theme.TEXT_PRIMARY), BorderLayout.NORTH);
        JPanel choices = Karo.panel(new java.awt.GridLayout(1, 4, 7, 0));
        for (var option : Theme.Accent.values()) {
            StyledButton swatch = new StyledButton(option.title, option.color, option.highlight,
                    Theme.PILL_ACTIVE_FG, 12, Theme.FONT_SMALL_BOLD) {
                @Override void recolor(Theme.Accent old) { /* Fixed palette sample. */ }
                @Override protected void paintComponent(java.awt.Graphics g) {
                    super.paintComponent(g);
                    if (Theme.accent == option) {
                        g.setColor(Theme.PILL_ACTIVE_FG);
                        g.fillRoundRect(getWidth()/2 - 10, getHeight()-7, 20, 3, 3, 3);
                    }
                }
            };
            swatch.setMinHeight(40);
            swatch.setMargin(new Insets(4, 2, 4, 2));
            swatch.addActionListener(e -> {
                try {
                    Component root = this;
                    while (root.getParent() != null) root = root.getParent();
                    Theme.changeAccent(root, option);
                    onAccentChanged.run();
                } catch (java.io.IOException ex) {
                    if (feedbackConsumer != null) feedbackConsumer.accept("Renk kaydedilemedi.");
                }
            });
            choices.add(swatch);
        }
        box.add(choices);
        return box;
    }

    private JPanel buildSyncSection() {
        RoundedPanel card = new RoundedPanel(20, Theme.BG_CARD, Theme.BORDER);
        card.setLayout(new BoxLayout(card, BoxLayout.Y_AXIS));
        card.setBorder(new EmptyBorder(18, 20, 18, 20));
        card.setAlignmentX(Component.LEFT_ALIGNMENT);

        JLabel title = new JLabel("Senkronizasyon");
        title.setFont(Theme.FONT_SECTION);
        title.setForeground(Theme.TEXT_PRIMARY);
        title.setAlignmentX(Component.LEFT_ALIGNMENT);

        autoSyncToggle = new ToggleSwitch(true, null);
        notifyToggle = new ToggleSwitch(true, null);
        forwardDesktopNotifsToggle = new ToggleSwitch(true, null);
        minimizedToggle = new ToggleSwitch(false, null);
        latencyToggle = new ToggleSwitch(true, null);
        maxHistoryField = styledInput("100");
        maxHistoryField.setColumns(6);

        card.add(title);
        card.add(Box.createVerticalStrut(24));
        card.add(toggleRow("Panoyu otomatik eşitle", autoSyncToggle));
        card.add(Box.createVerticalStrut(22));
        card.add(toggleRow("Telefon bildirimlerini burada göster", notifyToggle));
        card.add(Box.createVerticalStrut(22));
        card.add(toggleRow("Bildirimleri telefona gönder", forwardDesktopNotifsToggle));
        card.add(Box.createVerticalStrut(22));
        card.add(toggleRow("Sistem tepsisinde başlat", minimizedToggle));
        card.add(Box.createVerticalStrut(22));
        card.add(toggleRow("Ağ gecikmesini göster (ms)", latencyToggle));
        card.add(Box.createVerticalStrut(21));
        card.add(labeledRow("Pano geçmişi sınırı (1–500)", wrapInput(maxHistoryField)));
        return card;
    }

    private JPanel buildNetworkSection() {
        RoundedPanel card = new RoundedPanel(20, Theme.BG_CARD, Theme.BORDER);
        card.setLayout(new BoxLayout(card, BoxLayout.Y_AXIS));
        card.setBorder(new EmptyBorder(18, 20, 18, 20));
        card.setAlignmentX(Component.LEFT_ALIGNMENT);

        JLabel title = new JLabel("Bağlantı ve cihaz");
        title.setFont(Theme.FONT_SECTION);
        title.setForeground(Theme.TEXT_PRIMARY);
        title.setAlignmentX(Component.LEFT_ALIGNMENT);

        deviceNameField = styledInput("Masaüstü-PC");
        portField = styledInput("8765");

        modeControl = new SegmentedControl(
                List.of("Wi-Fi", "Bluetooth"),
                idx -> selectedMode = (idx == 0) ? ConnectionMode.QR_WIFI : ConnectionMode.BLUETOOTH
        );

        card.add(title);
        card.add(Box.createVerticalStrut(14));
        card.add(labeledRow("Cihaz adı", wrapInput(deviceNameField)));
        card.add(Box.createVerticalStrut(21));
        card.add(labeledRow("Varsayılan bağlantı", modeControl));
        card.add(Box.createVerticalStrut(21));
        card.add(labeledRow("Yerel ağ portu", wrapInput(portField)));
        card.add(Box.createVerticalStrut(14));
        card.add(buildServiceRow());
        if (ServiceInstaller.isWindows()) {
            card.add(Box.createVerticalStrut(14));
            card.add(buildWindowsFirewallRow());
        }
        return card;
    }

    private JPanel buildWindowsFirewallRow() {
        JPanel left = new JPanel();
        left.setOpaque(false);
        left.setLayout(new BoxLayout(left, BoxLayout.Y_AXIS));

        WrapLabel title = new WrapLabel(
                "Windows Güvenlik Duvarı İzni (Telefon Bağlantısı İçin)",
                Theme.FONT_BODY,
                Theme.TEXT_SECONDARY
        );

        firewallStatusLabel = new JLabel("Durum kontrol ediliyor...");
        firewallStatusLabel.setFont(Theme.FONT_SMALL);
        firewallStatusLabel.setForeground(Theme.TEXT_MUTED);
        firewallStatusLabel.setAlignmentX(Component.LEFT_ALIGNMENT);
        firewallStatusLabel.setMinimumSize(new Dimension(0, 0));
        refreshWindowsFirewallStatusAsync();

        left.add(title);
        left.add(Box.createVerticalStrut(3));
        left.add(firewallStatusLabel);

        JPanel actions = new JPanel(new FlowLayout(FlowLayout.LEFT, 8, 0));
        actions.setOpaque(false);

        StyledButton allowBtn = new StyledButton("İzin Ver", Theme.BG_INPUT, Theme.BG_CARD_ALT, Theme.ACCENT, 10, Theme.FONT_SMALL, Theme.BORDER);
        allowBtn.setMinHeight(28);
        allowBtn.setMargin(new Insets(5, 12, 5, 12));
        allowBtn.setToolTipText("Yönetici izni ile TCP/UDP portlarına Windows Güvenlik Duvarı kuralı ekler");
        allowBtn.addActionListener(e -> runWindowsFirewallAction());
        actions.add(allowBtn);

        return formRow(left, actions);
    }

    private void refreshWindowsFirewallStatusAsync() {
        if (firewallStatusLabel == null || !ServiceInstaller.isWindows()) {
            return;
        }
        Thread t = new Thread(() -> {
            boolean allowed = ServiceInstaller.isWindowsFirewallConfigured();
            SwingUtilities.invokeLater(() -> {
                if (firewallStatusLabel != null) {
                    firewallStatusLabel.setText(allowed
                            ? "Durum: TCP/UDP port izni tanımlı"
                            : "Durum: Kural bulunamadı (telefon bağlanamıyorsa izin verin)");
                    firewallStatusLabel.setForeground(allowed ? Theme.SUCCESS : Theme.WARNING);
                }
            });
        }, "agabridge-fw-check");
        t.setDaemon(true);
        t.start();
    }

    private void runWindowsFirewallAction() {
        if (firewallStatusLabel != null) {
            firewallStatusLabel.setText("Güvenlik duvarı izni ekleniyor (UAC onaylayın)...");
            firewallStatusLabel.setForeground(Theme.WARNING);
        }
        int port = SettingsStore.sanitizePort(portField.getText(), lastApplied.port());
        Thread t = new Thread(() -> {
            ServiceInstaller.Result result = ServiceInstaller.configureWindowsFirewall(port);
            SwingUtilities.invokeLater(() -> {
                refreshWindowsFirewallStatusAsync();
                if (feedbackConsumer != null) {
                    feedbackConsumer.accept(result.message());
                }
            });
        }, "agabridge-fw-config");
        t.setDaemon(true);
        t.start();
    }

    private JPanel buildServiceRow() {
        JPanel left = new JPanel();
        left.setOpaque(false);
        left.setLayout(new BoxLayout(left, BoxLayout.Y_AXIS));

        String osText = ServiceInstaller.isWindows() ? "Windows Başlangıç" : "Sistem Tepsisinde Başlangıç";
        WrapLabel title = new WrapLabel("Açılışta başlat (" + osText + ")", Theme.FONT_BODY, Theme.TEXT_SECONDARY);

        serviceStatusLabel = new JLabel();
        serviceStatusLabel.setFont(Theme.FONT_SMALL);
        serviceStatusLabel.setAlignmentX(Component.LEFT_ALIGNMENT);
        serviceStatusLabel.setMinimumSize(new Dimension(0, 0));
        refreshServiceStatus();

        left.add(title);
        left.add(Box.createVerticalStrut(3));
        left.add(serviceStatusLabel);

        JPanel actions = new JPanel(new FlowLayout(FlowLayout.LEFT, 8, 0));
        actions.setOpaque(false);

        StyledButton installBtn = new StyledButton("Sisteme Kur", Theme.BG_INPUT, Theme.BG_CARD_ALT, Theme.ACCENT, 10, Theme.FONT_SMALL, Theme.BORDER);
        installBtn.setMinHeight(28);
        installBtn.setMargin(new Insets(5, 12, 5, 12));
        installBtn.addActionListener(e -> runServiceAction(true));

        StyledButton uninstallBtn = new StyledButton("Kaldır", Theme.BG_INPUT, Theme.BG_CARD_ALT, Theme.DANGER, 10, Theme.FONT_SMALL, Theme.BORDER);
        uninstallBtn.setMinHeight(28);
        uninstallBtn.setMargin(new Insets(5, 12, 5, 12));
        uninstallBtn.addActionListener(e -> runServiceAction(false));

        actions.add(installBtn);
        actions.add(uninstallBtn);

        return formRow(left, actions);
    }

    private void refreshServiceStatus() {
        if (serviceStatusLabel == null) {
            return;
        }
        if (ServiceInstaller.isWindows()) {
            serviceStatusLabel.setText("Durum kontrol ediliyor...");
            serviceStatusLabel.setForeground(Theme.TEXT_MUTED);
            Thread t = new Thread(() -> {
                boolean installed = ServiceInstaller.isInstalled();
                SwingUtilities.invokeLater(() -> {
                    if (serviceStatusLabel != null) {
                        serviceStatusLabel.setText(installed ? "Durum: Sisteme kurulu" : "Durum: Kurulu değil");
                        serviceStatusLabel.setForeground(installed ? Theme.SUCCESS : Theme.TEXT_MUTED);
                    }
                });
            }, "agabridge-autostart-check");
            t.setDaemon(true);
            t.start();
            return;
        }
        boolean installed = ServiceInstaller.isInstalled();
        serviceStatusLabel.setText(installed ? "Durum: Sisteme kurulu" : "Durum: Kurulu değil");
        serviceStatusLabel.setForeground(installed ? Theme.SUCCESS : Theme.TEXT_MUTED);
    }

    private void runServiceAction(boolean install) {
        serviceStatusLabel.setText(install ? "Kuruluyor..." : "Kaldırılıyor...");
        serviceStatusLabel.setForeground(Theme.WARNING);
        Thread worker = new Thread(() -> {
            ServiceInstaller.Result result = install ? ServiceInstaller.install() : ServiceInstaller.uninstall();
            SwingUtilities.invokeLater(() -> {
                refreshServiceStatus();
                if (feedbackConsumer != null) {
                    feedbackConsumer.accept(result.message());
                }
            });
        }, "agabridge-service-installer");
        worker.setDaemon(true);
        worker.start();
    }

    private JPanel buildSaveBar() {
        JPanel bar = new JPanel(new FlowLayout(FlowLayout.RIGHT, 0, 0));
        bar.setOpaque(false);
        bar.setAlignmentX(Component.LEFT_ALIGNMENT);

        StyledButton saveBtn = new StyledButton("Ayarları kaydet", Theme.ACCENT, Theme.ACCENT_HOVER, Theme.PILL_ACTIVE_FG, 12, Theme.FONT_BODY_BOLD);
        saveBtn.addActionListener(e -> onSaveSettings.accept(collectSettings()));

        bar.add(saveBtn);
        return bar;
    }

    public final void applySettings(AppSettings settings) {
        if (settings == null) {
            return;
        }
        this.lastApplied = settings;
        selectedMode = settings.defaultMode();
        deviceNameField.setText(settings.deviceName());
        portField.setText(String.valueOf(settings.port()));
        maxHistoryField.setText(String.valueOf(settings.maxHistoryItems()));
        autoSyncToggle.setSelected(settings.autoSync(), false);
        notifyToggle.setSelected(settings.notifyOnReceive(), false);
        forwardDesktopNotifsToggle.setSelected(settings.forwardDesktopNotifications(), false);
        minimizedToggle.setSelected(settings.startMinimized(), false);
        latencyToggle.setSelected(settings.showLatency(), false);
        modeControl.setSelectedIndex(settings.defaultMode() == ConnectionMode.QR_WIFI ? 0 : 1, false);
    }

    private AppSettings collectSettings() {
        String name = deviceNameField.getText().trim();
        if (name.isEmpty()) {
            name = AppSettings.defaults().deviceName();
        }
        int port = SettingsStore.sanitizePort(portField.getText(), AppSettings.defaults().port());
        portField.setText(String.valueOf(port));
        int maxHistory = SettingsStore.sanitizeMaxHistory(maxHistoryField.getText(), AppSettings.defaults().maxHistoryItems());
        maxHistoryField.setText(String.valueOf(maxHistory));
        return new AppSettings(
                name,
                selectedMode,
                port,
                autoSyncToggle.isSelected(),
                notifyToggle.isSelected(),
                minimizedToggle.isSelected(),
                maxHistory,
                latencyToggle.isSelected(),
                lastApplied.uiZoomPercent(),
                lastApplied.alwaysOnTop(),
                lastApplied.sidebarExpanded(),
                forwardDesktopNotifsToggle.isSelected()
        );
    }

    private JPanel toggleRow(String labelText, ToggleSwitch toggle) {
        JPanel row = Karo.compactRow(new BorderLayout(12, 0));
        row.setOpaque(false);
        row.setAlignmentX(Component.LEFT_ALIGNMENT);

        WrapLabel label = new WrapLabel(labelText, Theme.FONT_BODY, Theme.TEXT_SECONDARY);

        row.add(label, BorderLayout.CENTER);
        row.add(centerVertically(toggle), BorderLayout.EAST);
        return row;
    }

    private JPanel labeledRow(String labelText, Component field) {
        WrapLabel label = new WrapLabel(labelText, Theme.FONT_BODY, Theme.TEXT_SECONDARY);
        return formRow(label, field);
    }

    private JPanel formRow(Component caption, Component control) {
        JPanel row = Karo.compactRow(new BorderLayout(0, 7));
        row.add(caption, BorderLayout.NORTH);
        row.add(control);
        return row;
    }

    private static JPanel centerVertically(Component comp) {
        JPanel p = new JPanel(new GridBagLayout());
        p.setOpaque(false);
        p.add(comp);
        return p;
    }

    private JPanel wrapInput(JTextField field) {
        RoundedPanel wrap = new RoundedPanel(12, Theme.BG_INPUT, Theme.BORDER, new BorderLayout());
        wrap.setBorder(new EmptyBorder(10, 14, 10, 14));
        wrap.add(field, BorderLayout.CENTER);
        return wrap;
    }

    private JTextField styledInput(String value) {
        JTextField tf = new JTextField(value, 18);
        tf.setOpaque(false);
        tf.setForeground(Theme.TEXT_PRIMARY);
        tf.setCaretColor(Theme.TEXT_PRIMARY);
        tf.setFont(Theme.FONT_BODY);
        tf.setBorder(BorderFactory.createEmptyBorder());
        return tf;
    }
}
