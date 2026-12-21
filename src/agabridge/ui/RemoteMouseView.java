package agabridge.ui;

import agabridge.service.RemoteMouseService;
import agabridge.service.SyncTransport;
import java.awt.BorderLayout;
import java.awt.Component;
import java.awt.Dimension;
import java.awt.FlowLayout;
import java.awt.Graphics;
import java.time.LocalTime;
import java.time.format.DateTimeFormatter;
import java.util.Locale;
import java.util.function.Consumer;
import javax.swing.Box;
import javax.swing.BoxLayout;
import javax.swing.JLabel;
import javax.swing.JPanel;
import javax.swing.SwingUtilities;
import javax.swing.border.EmptyBorder;

/**
 * Uzak Fare (Touchpad) kontrol sekmesi: masaustunden izin acilip kapatilir ve hassasiyet ayarlanir.
 */
public class RemoteMouseView extends JPanel {
    private static final DateTimeFormatter TIME_FMT = DateTimeFormatter.ofPattern("HH:mm:ss");

    private final RemoteMouseService mouseService;
    private final SyncTransport transport;
    private final Consumer<String> feedbackConsumer;

    private ToggleSwitch controlToggle;
    private RoundedPanel stateBadge;
    private JLabel stateBadgeLabel;
    private JLabel backendLabel;
    private JLabel sensitivityValueLabel;
    private JLabel scrollValueLabel;
    private JLabel lastActivityLabel;

    public RemoteMouseView(
            RemoteMouseService mouseService,
            SyncTransport transport,
            Consumer<String> feedbackConsumer
    ) {
        this.mouseService = mouseService;
        this.transport = transport;
        this.feedbackConsumer = feedbackConsumer;

        setOpaque(false);
        setLayout(new BorderLayout(0, 0));
        setBorder(new EmptyBorder(4, 22, 20, 22));
        JPanel access = Karo.stack(Karo.hero(Lang.text("Uzak fare", "Remote mouse"), Lang.text("Fare ve klavye", "Mouse and keyboard"), "mouse"), buildControlCard());
        JPanel controls = Karo.stack(buildTuningCard(), buildActivityCard());
        add(Karo.columns(access, controls, .41, 810));
        refreshStateLabels();
    }

    private JPanel buildControlCard() {
        RoundedPanel card = new RoundedPanel(20, Theme.BG_CARD, Theme.BORDER);
        card.setLayout(new BoxLayout(card, BoxLayout.Y_AXIS));
        card.setBorder(new EmptyBorder(20, 20, 20, 20));
        card.setAlignmentX(Component.LEFT_ALIGNMENT);

        JPanel headerRow = Karo.compactRow(new BorderLayout(12, 0));
        headerRow.setOpaque(false);
        headerRow.setAlignmentX(Component.LEFT_ALIGNMENT);

        JPanel titleGroup = new JPanel(new FlowLayout(FlowLayout.LEFT, 8, 2));
        titleGroup.setOpaque(false);
        titleGroup.setMinimumSize(new Dimension(0, 0));

        JLabel title = new JLabel(Lang.text("Erişim", "Access"));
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
                Lang.text("Açtığında bağlı telefon bu bilgisayarın imlecini ve klavyesini yönetebilir.", "Allow the connected phone to control your mouse and keyboard."),
                Theme.FONT_BODY,
                Theme.TEXT_SECONDARY
        );

        backendLabel = new JLabel(Lang.text("Sürücü  ·  ", "Driver  ·  ") + mouseService.getActiveBackend().getLabel());
        backendLabel.setFont(Theme.FONT_SMALL);
        backendLabel.setForeground(Theme.TEXT_MUTED);
        backendLabel.setAlignmentX(Component.LEFT_ALIGNMENT);
        backendLabel.setMinimumSize(new Dimension(0, 0));

        card.add(headerRow);
        card.add(Box.createVerticalStrut(10));
        card.add(desc);
        card.add(Box.createVerticalStrut(16));
        card.add(backendLabel);
        card.add(Box.createVerticalStrut(16));
        JPanel pad = new RoundedPanel(18, Theme.BG_INPUT, null, new BorderLayout()) {
            @Override protected void paintComponent(java.awt.Graphics g) {
                super.paintComponent(g);
                g.setColor(Theme.BORDER);
                for (int x = 16; x < getWidth() - 10; x += 15)
                    for (int y = 16; y < getHeight() - 10; y += 15) g.fillOval(x, y, 2, 2);
                int x = getWidth() / 2, y = getHeight() / 2;
                g.setColor(Theme.ACCENT);
                g.fillPolygon(new int[]{x-10,x-8,x+1,x+9,x+15,x+7,x+18},
                        new int[]{y-18,y+13,y+6,y+20,y+16,y+3,y+1},7);
            }
        };
        pad.setPreferredSize(new Dimension(0, Theme.scaled(130)));
        pad.setAlignmentX(LEFT_ALIGNMENT);
        card.add(pad);
        card.add(Box.createVerticalStrut(14));
        lastActivityLabel = Karo.label(Lang.text("Henüz hareket yok", "No activity yet"), Theme.FONT_SMALL, Theme.TEXT_MUTED);
        card.add(lastActivityLabel);
        return card;
    }

    private JPanel buildTuningCard() {
        RoundedPanel card = new RoundedPanel(20, Theme.BG_CARD, Theme.BORDER);
        card.setLayout(new BoxLayout(card, BoxLayout.Y_AXIS));
        card.setBorder(new EmptyBorder(20, 20, 20, 20));
        card.setAlignmentX(Component.LEFT_ALIGNMENT);

        JLabel title = new JLabel(Lang.text("Hareket ve kaydırma", "Motion and scrolling"));
        title.setFont(Theme.FONT_SECTION);
        title.setForeground(Theme.TEXT_PRIMARY);
        title.setAlignmentX(Component.LEFT_ALIGNMENT);

        int initialSens = (int) Math.round(mouseService.getSensitivity() * 10);
        sensitivityValueLabel = new JLabel(formatSensitivity(initialSens));
        sensitivityValueLabel.setFont(Theme.FONT_MONO);
        sensitivityValueLabel.setForeground(Theme.TEXT_PRIMARY);
        sensitivityValueLabel.setPreferredSize(new Dimension(52, 22));

        KaroSlider sensSlider = new KaroSlider(5, 30, initialSens, val -> {
            double sens = val / 10.0;
            mouseService.setSensitivity(sens);
            sensitivityValueLabel.setText(formatSensitivity(val));
        });

        int initialScroll = mouseService.getScrollSpeed();
        scrollValueLabel = new JLabel(initialScroll + "x");
        scrollValueLabel.setFont(Theme.FONT_MONO);
        scrollValueLabel.setForeground(Theme.TEXT_PRIMARY);
        scrollValueLabel.setPreferredSize(new Dimension(52, 22));

        KaroSlider scrollSlider = new KaroSlider(1, 5, initialScroll, val -> {
            mouseService.setScrollSpeed(val);
            scrollValueLabel.setText(val + "x");
        });

        ToggleSwitch naturalScrollToggle = new ToggleSwitch(mouseService.isNaturalScroll(), mouseService::setNaturalScroll);
        ToggleSwitch turkishLayoutToggle = new ToggleSwitch(mouseService.isTurkishKeyboardLayout(), mouseService::setTurkishKeyboardLayout);

        card.add(title);
        card.add(Box.createVerticalStrut(14));
        card.add(sliderRow(Lang.text("İmleç Hızı", "Pointer speed"), sensSlider, sensitivityValueLabel));
        card.add(Box.createVerticalStrut(12));
        card.add(sliderRow(Lang.text("Kaydırma Hızı", "Scroll speed"), scrollSlider, scrollValueLabel));
        card.add(Box.createVerticalStrut(12));
        card.add(toggleRow(Lang.text("Doğal kaydırma", "Natural scrolling"), naturalScrollToggle));
        card.add(Box.createVerticalStrut(12));
        card.add(toggleRow(Lang.text("Türkçe Q klavye", "Turkish Q keyboard"), turkishLayoutToggle));
        return card;
    }

    private JPanel buildActivityCard() {
        RoundedPanel card = new RoundedPanel(20, Theme.BG_CARD, Theme.BORDER);
        card.setLayout(new BoxLayout(card, BoxLayout.Y_AXIS));
        card.setBorder(new EmptyBorder(20, 20, 20, 20));
        card.setAlignmentX(Component.LEFT_ALIGNMENT);

        card.add(Karo.label(Lang.text("Dokunma hareketleri", "Touch gestures"), Theme.FONT_SECTION, Theme.TEXT_PRIMARY));
        JPanel gestures = Karo.panel(new java.awt.GridLayout(0, 1, 0, 6));
        gestures.setAlignmentX(LEFT_ALIGNMENT);
        String[][] shortcuts = {{Lang.text("Tek parmak", "One finger"), Lang.text("İmleci taşı", "Move pointer")}, {Lang.text("Dokun", "Tap"), Lang.text("Sol tık", "Left click")},
                {Lang.text("Basılı tut", "Long press"), Lang.text("Sağ tık", "Right click")}, {Lang.text("İki parmak", "Two fingers"), Lang.text("Kaydır", "Scroll")}, {Lang.text("Alt şerit", "Bottom bar"), Lang.text("Sol ve sağ tuş", "Left and right buttons")}};
        for (String[] entry : shortcuts) {
            JPanel row = new RoundedPanel(12, Theme.BG_INPUT, null, new BorderLayout());
            row.setBorder(new EmptyBorder(8, 14, 8, 14));
            row.add(Karo.label(entry[0], Theme.FONT_BODY, Theme.TEXT_PRIMARY));
            row.add(Karo.label(entry[1], Theme.FONT_BODY_BOLD, Theme.ACCENT), BorderLayout.EAST);
            gestures.add(row);
        }
        card.add(Box.createVerticalStrut(15));
        card.add(gestures);
        return card;
    }

    private static JPanel centerVertically(Component comp) {
        JPanel p = new JPanel(new java.awt.GridBagLayout());
        p.setOpaque(false);
        p.add(comp);
        return p;
    }

    private void handleToggleChanged(boolean enabled) {
        mouseService.setEnabled(enabled, msg -> SwingUtilities.invokeLater(() -> {
            backendLabel.setText(Lang.text("Sürücü  ·  ", "Driver  ·  ") + mouseService.getActiveBackend().getLabel());
            if (feedbackConsumer != null) {
                feedbackConsumer.accept(msg);
            }
        }));
        transport.sendMouseState(enabled);
        refreshStateLabels();
        if (feedbackConsumer != null) {
            feedbackConsumer.accept(enabled
                    ? Lang.text("Telefondan fare kontrolü açıldı.", "Remote mouse enabled.")
                    : Lang.text("Telefondan fare kontrolü kapatıldı.", "Remote mouse disabled."));
        }
    }

    public void setControlEnabledFromSystem(boolean enabled) {
        if (controlToggle.isSelected() != enabled) {
            controlToggle.setSelected(enabled, false);
        }
        mouseService.setEnabled(enabled, null);
        refreshStateLabels();
    }

    public void recordActivity(String text) {
        if (text == null || text.isBlank()) {
            return;
        }
        String now = LocalTime.now().format(TIME_FMT);
        lastActivityLabel.setText(Lang.text("Son etkinlik (", "Last activity (") + now + "): " + text);
        backendLabel.setText(Lang.text("Sürücü  ·  ", "Driver  ·  ") + mouseService.getActiveBackend().getLabel());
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
        backendLabel.setText(Lang.text("Sürücü  ·  ", "Driver  ·  ") + mouseService.getActiveBackend().getLabel());
    }

    private static String formatSensitivity(int tenths) {
        return String.format(Locale.US, "%.1fx", tenths / 10.0);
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
}
