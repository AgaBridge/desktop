package agabridge.ui;

import agabridge.model.AppSettings;
import agabridge.model.ConnectionMode;
import agabridge.service.ServiceInstaller;
import agabridge.service.SettingsStore;
import java.awt.BorderLayout;
import java.awt.Color;
import java.awt.Component;
import java.awt.Dimension;
import java.awt.FlowLayout;
import java.awt.GridBagLayout;
import java.awt.Insets;
import java.awt.event.ComponentAdapter;
import java.awt.event.ComponentEvent;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Consumer;
import javax.swing.BorderFactory;
import javax.swing.Box;
import javax.swing.BoxLayout;
import javax.swing.JLabel;
import javax.swing.JPanel;
import javax.swing.JScrollPane;
import javax.swing.JTextField;
import javax.swing.SwingUtilities;
import javax.swing.border.EmptyBorder;

/**
 * Ayarlar ekrani: kalici kullanici tercihlerini yukler ve kaydeder.
 */
public class SettingsView extends JPanel {
    private final Consumer<AppSettings> onSaveSettings;
    private final Consumer<String> feedbackConsumer;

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
    private final List<ResponsiveRow> stackableRows = new ArrayList<>();
    private boolean stackedMode = false;

    public SettingsView(AppSettings initialSettings, Consumer<AppSettings> onSaveSettings) {
        this(initialSettings, onSaveSettings, null);
    }

    public SettingsView(
            AppSettings initialSettings,
            Consumer<AppSettings> onSaveSettings,
            Consumer<String> feedbackConsumer
    ) {
        this.onSaveSettings = onSaveSettings;
        this.feedbackConsumer = feedbackConsumer;

        setOpaque(false);
        setLayout(new BorderLayout(0, 0));
        setBorder(new EmptyBorder(18, 24, 18, 18));

        ScrollablePanel contentWrap = new ScrollablePanel(new BorderLayout());
        contentWrap.setBorder(new EmptyBorder(4, 0, 4, 6));
        contentWrap.add(buildContent(), BorderLayout.NORTH);

        JScrollPane scroll = new JScrollPane(contentWrap);
        scroll.setOpaque(false);
        scroll.getViewport().setOpaque(false);
        ModernScrollBarUI.styleScrollPane(scroll, false);

        add(scroll, BorderLayout.CENTER);
        applySettings(initialSettings);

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

    private void applyResponsiveLayout() {
        int w = getWidth();
        if (w <= 0) {
            return;
        }
        float scale = Math.max(0.85f, Theme.getScale());
        boolean wantStack = (w - 48) < Math.round(520 * scale);
        if (wantStack != stackedMode) {
            stackedMode = wantStack;
            for (ResponsiveRow row : stackableRows) {
                row.setStacked(stackedMode);
            }
            revalidate();
            repaint();
        }
    }

    private JPanel buildContent() {
        JPanel stack = new JPanel();
        stack.setOpaque(false);
        stack.setLayout(new BoxLayout(stack, BoxLayout.Y_AXIS));

        stack.add(buildSyncSection());
        stack.add(Box.createVerticalStrut(16));
        stack.add(buildNetworkSection());
        stack.add(Box.createVerticalStrut(16));
        stack.add(buildSaveBar());
        return stack;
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
        card.add(Box.createVerticalStrut(14));
        card.add(toggleRow("Masaüstü panosundaki değişiklikleri otomatik algıla", autoSyncToggle));
        card.add(Box.createVerticalStrut(12));
        card.add(toggleRow("Telefondan gelen bildirimleri sistem uyarısı olarak göster", notifyToggle));
        card.add(Box.createVerticalStrut(12));
        card.add(toggleRow("Masaüstü bildirimlerini telefona gönder", forwardDesktopNotifsToggle));
        card.add(Box.createVerticalStrut(12));
        card.add(toggleRow("Uygulamayı sistem tepsisinde simge durumunda başlat", minimizedToggle));
        card.add(Box.createVerticalStrut(12));
        card.add(toggleRow("Üst çubukta canlı ağ gecikmesini (ms) göster", latencyToggle));
        card.add(Box.createVerticalStrut(12));
        card.add(labeledRow("Pano Geçmişi Limiti (1 - 500 öğe)", wrapInput(maxHistoryField)));
        return card;
    }

    private JPanel buildNetworkSection() {
        RoundedPanel card = new RoundedPanel(20, Theme.BG_CARD, Theme.BORDER);
        card.setLayout(new BoxLayout(card, BoxLayout.Y_AXIS));
        card.setBorder(new EmptyBorder(18, 20, 18, 20));
        card.setAlignmentX(Component.LEFT_ALIGNMENT);

        JLabel title = new JLabel("Bağlantı ve Cihaz");
        title.setFont(Theme.FONT_SECTION);
        title.setForeground(Theme.TEXT_PRIMARY);
        title.setAlignmentX(Component.LEFT_ALIGNMENT);

        deviceNameField = styledInput("Masaüstü-PC");
        portField = styledInput("8765");

        modeControl = new SegmentedControl(
                List.of("QR / Yerel Ağ", "Bluetooth"),
                idx -> selectedMode = (idx == 0) ? ConnectionMode.QR_WIFI : ConnectionMode.BLUETOOTH
        );

        card.add(title);
        card.add(Box.createVerticalStrut(14));
        card.add(labeledRow("Bu Cihazın Adı", wrapInput(deviceNameField)));
        card.add(Box.createVerticalStrut(12));
        card.add(labeledRow("Varsayılan Bağlantı Yöntemi", modeControl));
        card.add(Box.createVerticalStrut(12));
        card.add(labeledRow("Yerel Ağ Portu", wrapInput(portField)));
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

        JPanel actions = new JPanel(new FlowLayout(FlowLayout.RIGHT, 8, 0));
        actions.setOpaque(false);

        StyledButton allowBtn = new StyledButton("İzin Ver", Theme.BG_INPUT, Theme.BG_CARD_ALT, Theme.ACCENT, 10, Theme.FONT_SMALL, Theme.BORDER);
        allowBtn.setMinHeight(28);
        allowBtn.setMargin(new Insets(5, 12, 5, 12));
        allowBtn.setToolTipText("Yönetici izni ile TCP/UDP portlarına Windows Güvenlik Duvarı kuralı ekler");
        allowBtn.addActionListener(e -> runWindowsFirewallAction());
        actions.add(allowBtn);

        ResponsiveRow row = new ResponsiveRow(left, actions);
        stackableRows.add(row);
        return row;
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
        WrapLabel title = new WrapLabel("Bilgisayar Açılışında Otomatik Başlat (" + osText + ")", Theme.FONT_BODY, Theme.TEXT_SECONDARY);

        serviceStatusLabel = new JLabel();
        serviceStatusLabel.setFont(Theme.FONT_SMALL);
        serviceStatusLabel.setAlignmentX(Component.LEFT_ALIGNMENT);
        serviceStatusLabel.setMinimumSize(new Dimension(0, 0));
        refreshServiceStatus();

        left.add(title);
        left.add(Box.createVerticalStrut(3));
        left.add(serviceStatusLabel);

        JPanel actions = new JPanel(new FlowLayout(FlowLayout.RIGHT, 8, 0));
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

        ResponsiveRow row = new ResponsiveRow(left, actions);
        stackableRows.add(row);
        return row;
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

        StyledButton saveBtn = new StyledButton("Ayarları Kaydet", Theme.ACCENT, Theme.ACCENT_HOVER, Color.WHITE, 12, Theme.FONT_BODY_BOLD);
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
        JPanel row = new JPanel(new BorderLayout(12, 0));
        row.setOpaque(false);
        row.setAlignmentX(Component.LEFT_ALIGNMENT);

        WrapLabel label = new WrapLabel(labelText, Theme.FONT_BODY, Theme.TEXT_SECONDARY);

        row.add(label, BorderLayout.CENTER);
        row.add(centerVertically(toggle), BorderLayout.EAST);
        return row;
    }

    private JPanel labeledRow(String labelText, Component field) {
        WrapLabel label = new WrapLabel(labelText, Theme.FONT_BODY, Theme.TEXT_SECONDARY);
        ResponsiveRow row = new ResponsiveRow(label, field);
        stackableRows.add(row);
        return row;
    }

    private static final class ResponsiveRow extends JPanel {
        private final Component left;
        private final Component right;
        private final JPanel rightWrap;
        private boolean stacked = false;

        ResponsiveRow(Component left, Component right) {
            super(new BorderLayout(12, 0));
            this.left = left;
            this.right = right;
            this.rightWrap = centerVertically(right);
            setOpaque(false);
            setAlignmentX(Component.LEFT_ALIGNMENT);
            add(left, BorderLayout.CENTER);
            add(rightWrap, BorderLayout.EAST);
        }

        void setStacked(boolean stacked) {
            if (this.stacked == stacked) {
                return;
            }
            this.stacked = stacked;
            removeAll();
            if (stacked) {
                setLayout(new BorderLayout(0, 6));
                JPanel leftAlignedControl = new JPanel(new FlowLayout(FlowLayout.LEFT, 0, 0));
                leftAlignedControl.setOpaque(false);
                leftAlignedControl.add(right);
                add(left, BorderLayout.NORTH);
                add(leftAlignedControl, BorderLayout.SOUTH);
            } else {
                setLayout(new BorderLayout(12, 0));
                rightWrap.removeAll();
                rightWrap.add(right);
                add(left, BorderLayout.CENTER);
                add(rightWrap, BorderLayout.EAST);
            }
            revalidate();
        }
    }

    private static JPanel centerVertically(Component comp) {
        JPanel p = new JPanel(new GridBagLayout());
        p.setOpaque(false);
        p.add(comp);
        return p;
    }

    private JPanel wrapInput(JTextField field) {
        RoundedPanel wrap = new RoundedPanel(12, Theme.BG_INPUT, Theme.BORDER, new BorderLayout());
        wrap.setBorder(new EmptyBorder(6, 12, 6, 12));
        wrap.add(field, BorderLayout.CENTER);
        return wrap;
    }

    private JTextField styledInput(String value) {
        JTextField tf = new JTextField(value, 12);
        tf.setOpaque(false);
        tf.setForeground(Theme.TEXT_PRIMARY);
        tf.setCaretColor(Theme.TEXT_PRIMARY);
        tf.setFont(Theme.FONT_BODY);
        tf.setBorder(BorderFactory.createEmptyBorder());
        return tf;
    }
}
