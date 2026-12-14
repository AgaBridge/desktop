package agabridge.ui;

import agabridge.model.NotificationItem;
import agabridge.model.NotificationItem.Source;
import java.awt.BorderLayout;
import java.awt.Color;
import java.awt.Dimension;
import java.awt.FlowLayout;
import java.awt.Insets;
import java.awt.event.ComponentAdapter;
import java.awt.event.ComponentEvent;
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
import javax.swing.JScrollPane;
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
    private JPanel headerPanel;
    private JPanel titlesPanel;
    private JPanel rightControlsPanel;
    private boolean headerStacked = false;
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
        setBorder(new EmptyBorder(20, 24, 18, 24));

        add(buildHeader(), BorderLayout.NORTH);
        add(buildListSection(), BorderLayout.CENTER);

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
        int hostW = getWidth();
        if (hostW <= 0 || headerPanel == null || titlesPanel == null || rightControlsPanel == null) {
            return;
        }
        float scale = Math.max(0.85f, Theme.getScale());
        int contentW = Math.max(240, hostW - 48);
        boolean wantStack = contentW < Math.round(590 * scale);
        if (wantStack != headerStacked) {
            headerStacked = wantStack;
            headerPanel.removeAll();
            if (headerStacked) {
                headerPanel.setLayout(new BorderLayout(0, 8));
                rightControlsPanel.setLayout(new WrapLayout(FlowLayout.LEFT, 8, 4));
                headerPanel.add(titlesPanel, BorderLayout.NORTH);
                headerPanel.add(rightControlsPanel, BorderLayout.SOUTH);
            } else {
                headerPanel.setLayout(new BorderLayout(12, 0));
                rightControlsPanel.setLayout(new FlowLayout(FlowLayout.RIGHT, 8, 0));
                headerPanel.add(titlesPanel, BorderLayout.CENTER);
                headerPanel.add(rightControlsPanel, BorderLayout.EAST);
            }
            headerPanel.revalidate();
            revalidate();
            repaint();
        }
    }

    private JPanel buildHeader() {
        headerPanel = new JPanel(new BorderLayout(12, 0));
        headerPanel.setOpaque(false);

        titlesPanel = new JPanel();
        titlesPanel.setOpaque(false);
        titlesPanel.setLayout(new BoxLayout(titlesPanel, BoxLayout.Y_AXIS));
        titlesPanel.setMinimumSize(new Dimension(0, 0));

        JLabel title = new JLabel("Bildirimler");
        title.setFont(Theme.FONT_SECTION);
        title.setForeground(Theme.TEXT_PRIMARY);
        title.setMinimumSize(new Dimension(0, 0));

        countLabel = new JLabel("0 bildirim · Telefon ve masaüstü bildirimleri anlık listelenir");
        countLabel.setFont(Theme.FONT_SMALL);
        countLabel.setForeground(Theme.TEXT_SECONDARY);
        countLabel.setMinimumSize(new Dimension(0, 0));

        titlesPanel.add(title);
        titlesPanel.add(Box.createVerticalStrut(3));
        titlesPanel.add(countLabel);

        rightControlsPanel = new JPanel(new FlowLayout(FlowLayout.RIGHT, 8, 0));
        rightControlsPanel.setOpaque(false);

        SegmentedControl filterControl = new SegmentedControl(
                List.of("Tümü", "Telefon", "Masaüstü"),
                idx -> {
                    this.activeFilter = (idx == 1) ? FILTER_PHONE : (idx == 2 ? FILTER_DESKTOP : FILTER_ALL);
                    rebuildList();
                }
        );

        StyledButton clearBtn = new StyledButton(
                "Temizle",
                Theme.BG_CARD,
                Theme.DANGER,
                Theme.TEXT_SECONDARY,
                10,
                Theme.FONT_SMALL,
                Theme.BORDER
        );
        clearBtn.addActionListener(e -> onClearAll.run());

        rightControlsPanel.add(filterControl);
        rightControlsPanel.add(clearBtn);

        headerPanel.add(titlesPanel, BorderLayout.CENTER);
        headerPanel.add(rightControlsPanel, BorderLayout.EAST);
        return headerPanel;
    }

    private JPanel buildListSection() {
        JPanel wrap = new JPanel(new BorderLayout());
        wrap.setOpaque(false);

        listPanel = new JPanel();
        listPanel.setOpaque(false);
        listPanel.setLayout(new BoxLayout(listPanel, BoxLayout.Y_AXIS));
        listPanel.setBorder(new EmptyBorder(0, 0, 4, 4));

        ScrollablePanel listWrap = new ScrollablePanel(new BorderLayout());
        listWrap.setOpaque(false);
        listWrap.add(listPanel, BorderLayout.NORTH);

        JScrollPane scroll = new JScrollPane(listWrap);
        scroll.setOpaque(false);
        scroll.getViewport().setOpaque(false);
        ModernScrollBarUI.styleScrollPane(scroll, false);

        wrap.add(scroll, BorderLayout.CENTER);
        rebuildList();
        return wrap;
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

        if (shown == 0) {
            RoundedPanel emptyCard = new RoundedPanel(16, Theme.BG_CARD, Theme.BORDER, new BorderLayout());
            emptyCard.setBorder(new EmptyBorder(20, 18, 20, 18));

            WrapLabel emptyLabel = new WrapLabel(
                    "Henüz bildirim yok. Telefondan gelen aramalar, WhatsApp/uygulama bildirimleri ve masaüstü bildirimleri burada görünür.",
                    Theme.FONT_BODY,
                    Theme.TEXT_SECONDARY
            );
            emptyCard.add(emptyLabel, BorderLayout.CENTER);
            listPanel.add(emptyCard);
        }

        String summary = latestSnapshot.size() + " bildirim · Telefon ve masaüstü bildirimleri anlık listelenir";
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

        RoundedPanel card = new RoundedPanel(14, Theme.BG_CARD, Theme.BORDER, new BorderLayout(12, 4));
        card.setBorder(new EmptyBorder(12, 12, 12, 12));

        JPanel stripe = new JPanel();
        stripe.setBackground(accent);
        stripe.setPreferredSize(new Dimension(3, 34));

        JPanel left = new JPanel();
        left.setOpaque(false);
        left.setLayout(new BoxLayout(left, BoxLayout.Y_AXIS));
        left.setMinimumSize(new Dimension(0, 0));

        String appTag = (item.app() == null || item.app().isBlank()) ? item.source().getLabel() : item.app();
        String metaText = item.source().getLabel() + " · " + appTag + " · " + item.formattedTime();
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
                "Kopyala",
                Theme.BG_CARD_ALT,
                Theme.ACCENT,
                Theme.TEXT_PRIMARY,
                8,
                Theme.FONT_SMALL,
                Theme.BORDER
        );
        copyBtn.setMinHeight(btnH);
        copyBtn.setMargin(copyIns);
        copyBtn.addActionListener(e -> onCopyText.accept(item.copyableText()));

        StyledButton delBtn = new StyledButton(
                "Sil",
                Theme.BG_CARD_ALT,
                Theme.DANGER,
                Theme.TEXT_SECONDARY,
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

        card.add(stripe, BorderLayout.WEST);
        card.add(left, BorderLayout.CENTER);
        card.add(actions, BorderLayout.EAST);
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
