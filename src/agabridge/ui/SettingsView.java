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
        JPanel preferences = Karo.stack(Karo.hero(Lang.text("Ayarlar", "Settings"), Lang.text("Bu bilgisayar", "This computer"), "tune"), buildSyncSection(), buildLanguage());
        JPanel network = Karo.stack(buildNetworkSection(), buildColors(), buildSaveBar());
        add(Karo.columns(preferences, network, .48, 840));
        applySettings(initialSettings);
    }

    private JPanel buildLanguage() {
        JPanel box = Karo.card(new BorderLayout(0, 10));
        box.add(Karo.label(Lang.text("Dil", "Language"), Theme.FONT_SECTION, Theme.TEXT_PRIMARY), BorderLayout.NORTH);
        JLabel note = Karo.label("", Theme.FONT_SMALL, Theme.TEXT_SECONDARY);
        SegmentedControl languages = new SegmentedControl(java.util.List.of("Türkçe", "English"), index -> {
            try {
                agabridge.Language.save(index == 1);
                note.setVisible(false);
                if (javax.swing.SwingUtilities.getWindowAncestor(this) instanceof MainFrame frame) {
                    frame.refreshLanguage();
                } else {
                    Lang.refresh(this);
                    revalidate();
                    repaint();
                }
            } catch (java.io.IOException e) {
                for (Component child : box.getComponents()) {
                    if (child instanceof SegmentedControl control) control.setSelectedIndex(Lang.english() ? 1 : 0, false);
                }
                note.setText(Lang.text("Dil kaydedilemedi.", "Could not save language."));
                note.setVisible(true);
            }
        });
        languages.setName("language");
        languages.setSelectedIndex(Lang.english() ? 1 : 0, false);
        box.add(languages, BorderLayout.CENTER);
        box.add(note, BorderLayout.SOUTH);
        note.setVisible(false);
        return box;
    }

    private JPanel buildColors() {
        JPanel box = Karo.card(new BorderLayout(0, 12));
        box.add(Karo.label(Lang.text("Vurgu rengi", "Accent color"), Theme.FONT_SECTION, Theme.TEXT_PRIMARY), BorderLayout.NORTH);
        JPanel choices = Karo.panel(new java.awt.GridLayout(1, 4, 7, 0));
        for (var option : Theme.Accent.values()) {
            StyledButton swatch = new StyledButton(Lang.current(option.title), option.color, option.highlight,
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
                    if (feedbackConsumer != null) feedbackConsumer.accept(Lang.text("Renk kaydedilemedi.", "Cannot save color."));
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

        JLabel title = new JLabel(Lang.text("Senkronizasyon", "Sync"));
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
        card.add(toggleRow(Lang.text("Panoyu otomatik eşitle", "Sync clipboard automatically"), autoSyncToggle));
        card.add(Box.createVerticalStrut(22));
        card.add(toggleRow(Lang.text("Telefon bildirimlerini burada göster", "Show phone notifications here"), notifyToggle));
        card.add(Box.createVerticalStrut(22));
        card.add(toggleRow(Lang.text("Bildirimleri telefona gönder", "Send notifications to phone"), forwardDesktopNotifsToggle));
        card.add(Box.createVerticalStrut(22));
        card.add(toggleRow(Lang.text("Sistem tepsisinde başlat", "Start in system tray"), minimizedToggle));
        card.add(Box.createVerticalStrut(22));
        card.add(toggleRow(Lang.text("Ağ gecikmesini göster (ms)", "Show network latency (ms)"), latencyToggle));
        card.add(Box.createVerticalStrut(21));
        card.add(labeledRow(Lang.text("Pano geçmişi sınırı (1–500)", "Clipboard history limit (1–500)"), wrapInput(maxHistoryField)));
        return card;
    }

    private JPanel buildNetworkSection() {
        RoundedPanel card = new RoundedPanel(20, Theme.BG_CARD, Theme.BORDER);
        card.setLayout(new BoxLayout(card, BoxLayout.Y_AXIS));
        card.setBorder(new EmptyBorder(18, 20, 18, 20));
        card.setAlignmentX(Component.LEFT_ALIGNMENT);

        JLabel title = new JLabel(Lang.text("Bağlantı ve cihaz", "Device and connection"));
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
        card.add(labeledRow(Lang.text("Cihaz adı", "Device name"), wrapInput(deviceNameField)));
        card.add(Box.createVerticalStrut(21));
        card.add(labeledRow(Lang.text("Varsayılan bağlantı", "Default connection"), modeControl));
        card.add(Box.createVerticalStrut(21));
        card.add(labeledRow(Lang.text("Yerel ağ portu", "Local network port"), wrapInput(portField)));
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
                Lang.text("Windows Güvenlik Duvarı İzni (Telefon Bağlantısı İçin)", "Windows Firewall access for phone connection"),
                Theme.FONT_BODY,
                Theme.TEXT_SECONDARY
        );

        firewallStatusLabel = new JLabel(Lang.text("Durum kontrol ediliyor...", "Checking status..."));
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

        StyledButton allowBtn = new StyledButton(Lang.text("İzin Ver", "Allow"), Theme.BG_INPUT, Theme.BG_CARD_ALT, Theme.ACCENT, 10, Theme.FONT_SMALL, Theme.BORDER);
        allowBtn.setMinHeight(28);
        allowBtn.setMargin(new Insets(5, 12, 5, 12));
        allowBtn.setToolTipText(Lang.text("Yönetici izni ile TCP/UDP portlarına Windows Güvenlik Duvarı kuralı ekler", "Add Windows Firewall rules for TCP/UDP ports as administrator"));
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
                            ? Lang.text("Durum: TCP/UDP port izni tanımlı", "TCP/UDP ports allowed")
                            : Lang.text("Durum: Kural bulunamadı (telefon bağlanamıyorsa izin verin)", "No rule found. Allow access if your phone cannot connect."));
                    firewallStatusLabel.setForeground(allowed ? Theme.SUCCESS : Theme.WARNING);
                }
            });
        }, "agabridge-fw-check");
        t.setDaemon(true);
        t.start();
    }

    private void runWindowsFirewallAction() {
        if (firewallStatusLabel != null) {
            firewallStatusLabel.setText(Lang.text("Güvenlik duvarı izni ekleniyor (UAC onaylayın)...", "Adding firewall rule (approve UAC)..."));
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

        String osText = ServiceInstaller.isWindows()
                ? Lang.text("Açılışta başlat (Windows Başlangıç)", "Start at login (Windows startup)")
                : Lang.text("Açılışta başlat (Sistem Tepsisinde Başlangıç)", "Start in system tray at login");
        WrapLabel title = new WrapLabel(osText, Theme.FONT_BODY, Theme.TEXT_SECONDARY);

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

        StyledButton installBtn = new StyledButton(Lang.text("Sisteme Kur", "Install"), Theme.BG_INPUT, Theme.BG_CARD_ALT, Theme.ACCENT, 10, Theme.FONT_SMALL, Theme.BORDER);
        installBtn.setMinHeight(28);
        installBtn.setMargin(new Insets(5, 12, 5, 12));
        installBtn.addActionListener(e -> runServiceAction(true));

        StyledButton uninstallBtn = new StyledButton(Lang.text("Kaldır", "Remove"), Theme.BG_INPUT, Theme.BG_CARD_ALT, Theme.DANGER, 10, Theme.FONT_SMALL, Theme.BORDER);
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
            serviceStatusLabel.setText(Lang.text("Durum kontrol ediliyor...", "Checking status..."));
            serviceStatusLabel.setForeground(Theme.TEXT_MUTED);
            Thread t = new Thread(() -> {
                boolean installed = ServiceInstaller.isInstalled();
                SwingUtilities.invokeLater(() -> {
                    if (serviceStatusLabel != null) {
                        serviceStatusLabel.setText(installed ? Lang.text("Durum: Sisteme kurulu", "Status: Installed") : Lang.text("Durum: Kurulu değil", "Status: Not installed"));
                        serviceStatusLabel.setForeground(installed ? Theme.SUCCESS : Theme.TEXT_MUTED);
                    }
                });
            }, "agabridge-autostart-check");
            t.setDaemon(true);
            t.start();
            return;
        }
        boolean installed = ServiceInstaller.isInstalled();
        serviceStatusLabel.setText(installed ? Lang.text("Durum: Sisteme kurulu", "Status: Installed") : Lang.text("Durum: Kurulu değil", "Status: Not installed"));
        serviceStatusLabel.setForeground(installed ? Theme.SUCCESS : Theme.TEXT_MUTED);
    }

    private void runServiceAction(boolean install) {
        serviceStatusLabel.setText(install ? Lang.text("Kuruluyor...", "Installing...") : Lang.text("Kaldırılıyor...", "Removing..."));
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

        StyledButton saveBtn = new StyledButton(Lang.text("Ayarları kaydet", "Save settings"), Theme.ACCENT, Theme.ACCENT_HOVER, Theme.PILL_ACTIVE_FG, 12, Theme.FONT_BODY_BOLD);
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
