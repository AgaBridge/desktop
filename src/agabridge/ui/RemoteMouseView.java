package agabridge.ui;

import agabridge.service.RemoteMouseService;
import agabridge.service.SyncTransport;
import java.awt.BorderLayout;
import java.awt.Color;
import java.awt.Component;
import java.awt.Cursor;
import java.awt.Dimension;
import java.awt.FlowLayout;
import java.awt.Graphics;
import java.awt.Graphics2D;
import java.awt.RenderingHints;
import java.awt.event.MouseAdapter;
import java.awt.event.MouseEvent;
import java.awt.event.MouseMotionAdapter;
import java.time.LocalTime;
import java.time.format.DateTimeFormatter;
import java.util.Locale;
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
        setBorder(new EmptyBorder(18, 24, 18, 18));

        ScrollablePanel contentWrap = new ScrollablePanel(new BorderLayout());
        contentWrap.setBorder(new EmptyBorder(2, 0, 4, 6));
        contentWrap.add(buildContent(), BorderLayout.NORTH);

        JScrollPane scroll = new JScrollPane(contentWrap);
        scroll.setOpaque(false);
        scroll.getViewport().setOpaque(false);
        ModernScrollBarUI.styleScrollPane(scroll, false);

        add(scroll, BorderLayout.CENTER);
        refreshStateLabels();
    }

    private JPanel buildContent() {
        JPanel stack = new JPanel();
        stack.setOpaque(false);
        stack.setLayout(new BoxLayout(stack, BoxLayout.Y_AXIS));

        stack.add(buildControlCard());
        stack.add(Box.createVerticalStrut(14));
        stack.add(buildTuningCard());
        stack.add(Box.createVerticalStrut(14));
        stack.add(buildActivityCard());
        return stack;
    }

    private JPanel buildControlCard() {
        RoundedPanel card = new RoundedPanel(20, Theme.BG_CARD, Theme.BORDER);
        card.setLayout(new BoxLayout(card, BoxLayout.Y_AXIS));
        card.setBorder(new EmptyBorder(16, 18, 16, 18));
        card.setAlignmentX(Component.LEFT_ALIGNMENT);

        JPanel headerRow = new JPanel(new BorderLayout(12, 0));
        headerRow.setOpaque(false);
        headerRow.setAlignmentX(Component.LEFT_ALIGNMENT);

        JPanel titleGroup = new JPanel(new WrapLayout(FlowLayout.LEFT, 10, 2));
        titleGroup.setOpaque(false);
        titleGroup.setMinimumSize(new Dimension(0, 0));

        JLabel title = new JLabel("Telefondan Fare Kontrolü");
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
                "Güvenlik için varsayılan kapalıdır. Anahtarı açtığınızda bağlı telefondaki Uzak Fare sekmesinden imleci ve klavyeyi yönetebilirsiniz.",
                Theme.FONT_BODY,
                Theme.TEXT_SECONDARY
        );

        backendLabel = new JLabel("Girdi Sürücüsü: " + mouseService.getActiveBackend().getLabel());
        backendLabel.setFont(Theme.FONT_SMALL);
        backendLabel.setForeground(Theme.TEXT_MUTED);
        backendLabel.setAlignmentX(Component.LEFT_ALIGNMENT);
        backendLabel.setMinimumSize(new Dimension(0, 0));

        card.add(headerRow);
        card.add(Box.createVerticalStrut(10));
        card.add(desc);
        card.add(Box.createVerticalStrut(8));
        card.add(backendLabel);
        return card;
    }

    private JPanel buildTuningCard() {
        RoundedPanel card = new RoundedPanel(20, Theme.BG_CARD, Theme.BORDER);
        card.setLayout(new BoxLayout(card, BoxLayout.Y_AXIS));
        card.setBorder(new EmptyBorder(16, 18, 16, 18));
        card.setAlignmentX(Component.LEFT_ALIGNMENT);

        JLabel title = new JLabel("Hareket ve Kaydırma");
        title.setFont(Theme.FONT_SECTION);
        title.setForeground(Theme.TEXT_PRIMARY);
        title.setAlignmentX(Component.LEFT_ALIGNMENT);

        int initialSens = (int) Math.round(mouseService.getSensitivity() * 10);
        sensitivityValueLabel = new JLabel(formatSensitivity(initialSens));
        sensitivityValueLabel.setFont(Theme.FONT_MONO);
        sensitivityValueLabel.setForeground(Theme.TEXT_PRIMARY);
        sensitivityValueLabel.setPreferredSize(new Dimension(52, 22));

        DarkSlider sensSlider = new DarkSlider(5, 30, initialSens, val -> {
            double sens = val / 10.0;
            mouseService.setSensitivity(sens);
            sensitivityValueLabel.setText(formatSensitivity(val));
        });

        int initialScroll = mouseService.getScrollSpeed();
        scrollValueLabel = new JLabel(initialScroll + "x");
        scrollValueLabel.setFont(Theme.FONT_MONO);
        scrollValueLabel.setForeground(Theme.TEXT_PRIMARY);
        scrollValueLabel.setPreferredSize(new Dimension(52, 22));

        DarkSlider scrollSlider = new DarkSlider(1, 5, initialScroll, val -> {
            mouseService.setScrollSpeed(val);
            scrollValueLabel.setText(val + "x");
        });

        ToggleSwitch naturalScrollToggle = new ToggleSwitch(mouseService.isNaturalScroll(), mouseService::setNaturalScroll);
        ToggleSwitch turkishLayoutToggle = new ToggleSwitch(mouseService.isTurkishKeyboardLayout(), mouseService::setTurkishKeyboardLayout);

        card.add(title);
        card.add(Box.createVerticalStrut(14));
        card.add(sliderRow("İmleç Hızı", sensSlider, sensitivityValueLabel));
        card.add(Box.createVerticalStrut(12));
        card.add(sliderRow("Kaydırma Hızı", scrollSlider, scrollValueLabel));
        card.add(Box.createVerticalStrut(12));
        card.add(toggleRow("Doğal Kaydırma (parmak yönüyle kaydır)", naturalScrollToggle));
        card.add(Box.createVerticalStrut(12));
        card.add(toggleRow("Türkçe Q Klavye Düzeni (uzaktan yazma)", turkishLayoutToggle));
        return card;
    }

    private JPanel buildActivityCard() {
        RoundedPanel card = new RoundedPanel(20, Theme.BG_CARD, Theme.BORDER);
        card.setLayout(new BoxLayout(card, BoxLayout.Y_AXIS));
        card.setBorder(new EmptyBorder(16, 18, 16, 18));
        card.setAlignmentX(Component.LEFT_ALIGNMENT);

        JLabel title = new JLabel("Telefon Touchpad Hareketleri");
        title.setFont(Theme.FONT_SECTION);
        title.setForeground(Theme.TEXT_PRIMARY);
        title.setAlignmentX(Component.LEFT_ALIGNMENT);

        JPanel gestureChips = new JPanel(new WrapLayout(FlowLayout.LEFT, 8, 6));
        gestureChips.setOpaque(false);
        gestureChips.setAlignmentX(Component.LEFT_ALIGNMENT);
        gestureChips.add(buildGestureChip("Tek parmak", "İmleç"));
        gestureChips.add(buildGestureChip("Dokun", "Sol tık"));
        gestureChips.add(buildGestureChip("Basılı tut", "Sağ tık"));
        gestureChips.add(buildGestureChip("İki parmak", "Kaydır"));
        gestureChips.add(buildGestureChip("Alt şerit", "Sol / Sağ tuş"));

        lastActivityLabel = new JLabel("Son etkinlik: Henüz fare hareketi alınmadı.");
        lastActivityLabel.setFont(Theme.FONT_SMALL);
        lastActivityLabel.setForeground(Theme.TEXT_MUTED);
        lastActivityLabel.setAlignmentX(Component.LEFT_ALIGNMENT);
        lastActivityLabel.setMinimumSize(new Dimension(0, 0));

        card.add(title);
        card.add(Box.createVerticalStrut(8));
        card.add(gestureChips);
        card.add(Box.createVerticalStrut(10));
        card.add(lastActivityLabel);
        return card;
    }

    private JPanel buildGestureChip(String gesture, String action) {
        RoundedPanel chip = new RoundedPanel(10, Theme.BG_INPUT, Theme.BORDER_SUBTLE, new FlowLayout(FlowLayout.LEFT, 6, 4));
        JLabel gLbl = new JLabel(gesture + ":");
        gLbl.setFont(Theme.FONT_SMALL_BOLD);
        gLbl.setForeground(Theme.TEXT_PRIMARY);
        JLabel aLbl = new JLabel(action);
        aLbl.setFont(Theme.FONT_SMALL);
        aLbl.setForeground(Theme.TEXT_SECONDARY);
        chip.add(gLbl);
        chip.add(aLbl);
        return chip;
    }

    private static JPanel centerVertically(Component comp) {
        JPanel p = new JPanel(new java.awt.GridBagLayout());
        p.setOpaque(false);
        p.add(comp);
        return p;
    }

    private void handleToggleChanged(boolean enabled) {
        mouseService.setEnabled(enabled, msg -> SwingUtilities.invokeLater(() -> {
            backendLabel.setText("Girdi Sürücüsü: " + mouseService.getActiveBackend().getLabel());
            if (feedbackConsumer != null) {
                feedbackConsumer.accept(msg);
            }
        }));
        transport.sendMouseState(enabled);
        refreshStateLabels();
        if (feedbackConsumer != null) {
            feedbackConsumer.accept(enabled
                    ? "Telefondan fare kontrolü açıldı."
                    : "Telefondan fare kontrolü kapatıldı.");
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
        lastActivityLabel.setText("Son etkinlik (" + now + "): " + text);
        backendLabel.setText("Girdi Sürücüsü: " + mouseService.getActiveBackend().getLabel());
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
        backendLabel.setText("Girdi Sürücüsü: " + mouseService.getActiveBackend().getLabel());
    }

    private static String formatSensitivity(int tenths) {
        return String.format(Locale.US, "%.1fx", tenths / 10.0);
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
