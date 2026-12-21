package agabridge.ui;

import agabridge.model.NotificationItem;
import agabridge.model.NotificationItem.Source;
import java.awt.BorderLayout;
import java.awt.Color;
import java.awt.Dimension;
import java.awt.FlowLayout;
import java.awt.Insets;
import java.awt.event.MouseAdapter;
import java.awt.event.MouseEvent;
import java.util.Collections;
import java.util.List;
import java.util.function.Consumer;
import java.util.function.IntConsumer;
import javax.swing.Box;
import javax.swing.BoxLayout;
import javax.swing.JLabel;
import javax.swing.JPanel;
import javax.swing.border.EmptyBorder;

/**
 * Telefondan ve masaustunden senkronize edilen bildirimlerin listelendigi sayfa.
 */
public class NotificationsView extends JPanel {
    private static final String FILTER_ALL = "ALL";
    private static final String FILTER_PHONE = "PHONE";
    private static final String FILTER_DESKTOP = "DESKTOP";

    private final Consumer<String> onCopyText;
    private final IntConsumer onDeleteItem;
    private final Runnable onClearAll;

    private List<NotificationItem> latestSnapshot = Collections.emptyList();
    private String activeFilter = FILTER_ALL;
    private Karo.History history;
    private JPanel listPanel;
    private JLabel countLabel;

    public NotificationsView(
            Consumer<String> onCopyText,
            IntConsumer onDeleteItem,
            Runnable onClearAll
    ) {
        this.onCopyText = onCopyText;
        this.onDeleteItem = onDeleteItem;
        this.onClearAll = onClearAll;

        setOpaque(false);
        setLayout(new BorderLayout(0, 14));
        setBorder(new EmptyBorder(4, 22, 20, 22));
        JPanel inbox = Karo.card(new BorderLayout(0, 14));
        JPanel heading = Karo.panel(new BorderLayout(10, 0));
        countLabel = Karo.label("", Theme.FONT_SMALL_BOLD, Theme.TEXT_SECONDARY);
        heading.add(Karo.label(Lang.text("Bildirim geçmişi", "Notification history"), Theme.FONT_SECTION, Theme.TEXT_PRIMARY));
        heading.add(countLabel, BorderLayout.EAST);
        inbox.add(heading, BorderLayout.NORTH);
        listPanel = Karo.panel(null);
        listPanel.setLayout(new BoxLayout(listPanel, BoxLayout.Y_AXIS));
        history = new Karo.History(listPanel, "bell", Lang.text("Bildirim yok", "No notifications"), Lang.text("Yeni bildirimler burada görünür.", "New notifications appear here."));
        inbox.add(history);

        JPanel filters = Karo.card(new BorderLayout(0, 16));
        filters.add(Karo.label(Lang.text("Kaynak", "Source"), Theme.FONT_SECTION, Theme.TEXT_PRIMARY), BorderLayout.NORTH);
        JPanel choices = Karo.panel(new java.awt.GridLayout(3, 1, 0, 8));
        String[] names = {Lang.text("Tümü", "All"), Lang.text("Telefon", "Phone"), Lang.text("Masaüstü", "Desktop")};
        String[] keys = {FILTER_ALL, FILTER_PHONE, FILTER_DESKTOP};
        for (int i = 0; i < names.length; i++) {
            String key = keys[i];
            StyledButton button = new StyledButton(names[i], i == 0 ? Theme.ACCENT : Theme.BG_INPUT,
                    i == 0 ? Theme.ACCENT_HOVER : Theme.BG_CARD_ALT, i == 0 ? Theme.PILL_ACTIVE_FG : Theme.TEXT_PRIMARY);
            button.setHorizontalAlignment(JLabel.LEFT);
            button.setMinHeight(44);
            button.addActionListener(e -> {
                activeFilter = key;
                for (var child : choices.getComponents()) {
                    boolean on = child == button;
                    ((StyledButton) child).setColors(on ? Theme.ACCENT : Theme.BG_INPUT,
                            on ? Theme.ACCENT_HOVER : Theme.BG_CARD_ALT, on ? Theme.PILL_ACTIVE_FG : Theme.TEXT_PRIMARY);
                }
                rebuildList();
            });
            choices.add(button);
        }
        filters.add(Karo.stack(choices, null));
        StyledButton clear = new StyledButton(Lang.text("Geçmişi temizle", "Clear history"), Theme.BG_CARD_ALT, Theme.BORDER, Theme.DANGER);
        clear.addActionListener(e -> onClearAll.run());
        filters.add(clear, BorderLayout.SOUTH);
        JPanel left = Karo.stack(Karo.hero(Lang.text("Bildirimler", "Notifications"), Lang.text("Telefon ve bilgisayar", "Phone and computer"), "alerts"), filters);
        add(Karo.columns(left, inbox, .36, 825));
        rebuildList();
    }

    public void renderItems(List<NotificationItem> items) {
        this.latestSnapshot = (items == null) ? Collections.emptyList() : items;
        rebuildList();
    }

    private void rebuildList() {
        listPanel.removeAll();
        int shown = 0;
        for (int i = 0; i < latestSnapshot.size(); i++) {
            NotificationItem item = latestSnapshot.get(i);
            if (FILTER_PHONE.equals(activeFilter) && item.source() != Source.PHONE) {
                continue;
            }
            if (FILTER_DESKTOP.equals(activeFilter) && item.source() != Source.DESKTOP) {
                continue;
            }
            listPanel.add(buildNotificationRow(item, i));
            listPanel.add(Box.createVerticalStrut(8));
            shown++;
        }

        history.showRows(shown > 0);
        String summary = shown + " bildirim";
        countLabel.setText(summary);
        countLabel.setToolTipText(summary);
        listPanel.revalidate();
        listPanel.repaint();
    }

    private JPanel buildNotificationRow(NotificationItem item, int index) {
        Color accent = (item.source() == Source.PHONE) ? Theme.ACCENT : Theme.TEXT_SECONDARY;
        if ("CALL_RINGING".equals(item.kind()) || "CALL_MISSED".equals(item.kind())) {
            accent = new Color(52, 211, 153);
        }

        RoundedPanel card = new RoundedPanel(16, Theme.BG_INPUT, null, new BorderLayout(12, 4));
        card.setBorder(new EmptyBorder(12, 12, 12, 12));

        JPanel left = new JPanel();
        left.setOpaque(false);
        left.setLayout(new BoxLayout(left, BoxLayout.Y_AXIS));
        left.setMinimumSize(new Dimension(0, 0));

        String appTag = (item.app() == null || item.app().isBlank()) ? Lang.text(item.source().getLabel(), item.source().name().equals("PHONE") ? "Phone" : "Desktop") : item.app();
        String metaText = Lang.text(item.source().getLabel(), item.source().name().equals("PHONE") ? "Phone" : "Desktop") + " · " + appTag + " · " + item.formattedTime();
        JLabel metaLabel = new JLabel(metaText);
        metaLabel.putClientProperty("html.disable", Boolean.TRUE);
        metaLabel.setFont(Theme.FONT_SMALL);
        metaLabel.setForeground(accent);
        metaLabel.setMinimumSize(new Dimension(0, 0));

        JLabel titleLabel = new JLabel(truncate(item.title(), 100));
        titleLabel.putClientProperty("html.disable", Boolean.TRUE);
        titleLabel.setFont(Theme.FONT_BODY_BOLD);
        titleLabel.setForeground(Theme.TEXT_PRIMARY);
        titleLabel.setMinimumSize(new Dimension(0, 0));
        titleLabel.setToolTipText(item.title());

        left.add(metaLabel);
        left.add(Box.createVerticalStrut(3));
        left.add(titleLabel);

        if (item.body() != null && !item.body().isBlank() && !item.body().equals(item.title())) {
            JLabel bodyLabel = new JLabel(truncate(item.body(), 150));
            bodyLabel.putClientProperty("html.disable", Boolean.TRUE);
            bodyLabel.setFont(Theme.FONT_BODY);
            bodyLabel.setForeground(Theme.TEXT_SECONDARY);
            bodyLabel.setMinimumSize(new Dimension(0, 0));
            bodyLabel.setToolTipText(item.body());
            left.add(Box.createVerticalStrut(2));
            left.add(bodyLabel);
        }

        JPanel actions = new JPanel(new FlowLayout(FlowLayout.RIGHT, 6, 0));
        actions.setOpaque(false);
        int btnH = Math.max(24, Theme.scaled(26));
        Insets copyIns = new Insets(Theme.scaled(3), Theme.scaled(10), Theme.scaled(3), Theme.scaled(10));
        Insets delIns = new Insets(Theme.scaled(3), Theme.scaled(8), Theme.scaled(3), Theme.scaled(8));

        StyledButton copyBtn = new StyledButton(
                Lang.text("Kopyala", "Copy"),
                Theme.BG_CARD_ALT,
                Theme.BORDER,
                Theme.TEXT_PRIMARY,
                8,
                Theme.FONT_SMALL,
                Theme.BORDER
        );
        copyBtn.setMinHeight(btnH);
        copyBtn.setMargin(copyIns);
        copyBtn.addActionListener(e -> onCopyText.accept(item.copyableText()));

        StyledButton delBtn = new StyledButton(
                Lang.text("Sil", "Delete"),
                Theme.BG_CARD_ALT,
                Theme.DANGER_HOVER,
                Theme.TEXT_PRIMARY,
                8,
                Theme.FONT_SMALL,
                Theme.BORDER
        );
        delBtn.setMinHeight(btnH);
        delBtn.setMargin(delIns);
        delBtn.addActionListener(e -> onDeleteItem.accept(index));

        actions.add(copyBtn);
        actions.add(delBtn);

        card.addMouseListener(new MouseAdapter() {
            @Override
            public void mouseEntered(MouseEvent e) {
                card.setBorderColor(Theme.ACCENT);
            }

            @Override
            public void mouseExited(MouseEvent e) {
                card.setBorderColor(Theme.BORDER);
            }
        });

        card.add(Karo.art("bell", 26, 26), BorderLayout.WEST);
        card.add(left, BorderLayout.CENTER);
        card.add(actions, BorderLayout.EAST);
        card.setToolTipText(Lang.text("Bildirim detayını aç", "Open notification details"));
        NotificationDetails.bind(card, () -> NotificationDetails.show(card, item, onCopyText));
        return card;
    }

    private static String truncate(String text, int max) {
        if (text == null) {
            return "";
        }
        String single = text.replace('\r', ' ').replace('\n', ' ').trim();
        return single.length() > max ? single.substring(0, max - 1) + "…" : single;
    }
}
