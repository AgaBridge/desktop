package agabridge.ui;

import agabridge.model.ClipboardItem;
import agabridge.model.ClipboardItem.Source;
import java.awt.BorderLayout;
import java.awt.Cursor;
import java.awt.Dimension;
import java.awt.FlowLayout;
import java.awt.FontMetrics;
import java.awt.Graphics;
import java.awt.Graphics2D;
import java.awt.Insets;
import java.awt.RenderingHints;
import java.awt.event.ActionEvent;
import java.awt.event.InputEvent;
import java.awt.event.KeyEvent;
import java.awt.event.MouseAdapter;
import java.awt.event.MouseEvent;
import java.util.Collections;
import java.util.List;
import java.util.function.Consumer;
import java.util.function.IntConsumer;
import javax.swing.AbstractAction;
import javax.swing.BorderFactory;
import javax.swing.Box;
import javax.swing.BoxLayout;
import javax.swing.JLabel;
import javax.swing.JPanel;
import javax.swing.JScrollPane;
import javax.swing.JTextArea;
import javax.swing.JTextField;
import javax.swing.KeyStroke;
import javax.swing.border.EmptyBorder;
import javax.swing.event.DocumentEvent;
import javax.swing.event.DocumentListener;

/**
 * Pano düzenleyicisi ve aranabilir geçmiş.
 */
public class ClipboardView extends JPanel {
    private static final String FILTER_ALL = "ALL";
    private static final String FILTER_DESKTOP = "DESKTOP";
    private static final String FILTER_PHONE = "PHONE";

    private final Consumer<String> onSendDesktopText;
    private final Consumer<String> onCopyItem;
    private final IntConsumer onDeleteItem;
    private final Runnable onClearAll;
    private final Consumer<JTextArea> onPullSystemClipboard;

    private List<ClipboardItem> latestSnapshot = Collections.emptyList();
    private String activeFilter = FILTER_ALL;
    private JTextField searchField;
    private JLabel clearSearchBtn;
    private JTextArea composeArea;
    private JPanel listPanel;
    private JLabel countLabel;
    private Karo.History history;

    public ClipboardView(
            Consumer<String> onSendDesktopText,
            Consumer<String> onCopyItem,
            IntConsumer onDeleteItem,
            Runnable onClearAll,
            Consumer<JTextArea> onPullSystemClipboard
    ) {
        this.onSendDesktopText = onSendDesktopText;
        this.onCopyItem = onCopyItem;
        this.onDeleteItem = onDeleteItem;
        this.onClearAll = onClearAll;
        this.onPullSystemClipboard = onPullSystemClipboard;

        setOpaque(false);
        setLayout(new BorderLayout(0, 14));
        setBorder(new EmptyBorder(4, 22, 20, 22));
        JPanel editor = Karo.stack(Karo.hero(Lang.text("Pano", "Clipboard"), Lang.text("Bilgisayardan telefona", "From computer to phone"), "clip"), buildComposeCard());
        add(Karo.columns(editor, buildHistorySection(), .40, 814));
        renderItems(List.of());
    }

    private void sendComposeText() {
        String text = composeArea.getText().trim();
        if (!text.isEmpty()) {
            onSendDesktopText.accept(text);
            composeArea.setText("");
        }
    }

    private JPanel buildComposeCard() {
        RoundedPanel card = new RoundedPanel(20, Theme.BG_CARD, Theme.BORDER, new BorderLayout(0, 10));
        card.setBorder(new EmptyBorder(14, 18, 14, 18));

        JLabel title = new JLabel(Lang.text("Yeni metin", "New text"));
        title.setFont(Theme.FONT_SECTION);
        title.setForeground(Theme.TEXT_PRIMARY);

        RoundedPanel inputWrap = new RoundedPanel(14, Theme.BG_INPUT, Theme.BORDER, new BorderLayout());
        inputWrap.setBorder(new EmptyBorder(14, 14, 14, 14));

        composeArea = new JTextArea(6, 18) {
            @Override
            protected void paintComponent(Graphics g) {
                super.paintComponent(g);
                if (getText().isEmpty()) {
                    Graphics2D g2 = (Graphics2D) g.create();
                    g2.setRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING, RenderingHints.VALUE_TEXT_ANTIALIAS_ON);
                    g2.setFont(getFont());
                    g2.setColor(Theme.TEXT_MUTED);
                    FontMetrics fm = g2.getFontMetrics();
                    g2.drawString(Lang.text("Metin yaz veya yapıştır…", "Type or paste text…"), 2, fm.getAscent() + 1);
                    g2.dispose();
                }
            }
        };
        composeArea.setLineWrap(true);
        composeArea.setWrapStyleWord(true);
        composeArea.setOpaque(false);
        composeArea.setForeground(Theme.TEXT_PRIMARY);
        composeArea.setCaretColor(Theme.TEXT_PRIMARY);
        composeArea.setFont(Theme.uiFont(java.awt.Font.PLAIN, 15));
        composeArea.setBorder(BorderFactory.createEmptyBorder());
        composeArea.getInputMap().put(KeyStroke.getKeyStroke(KeyEvent.VK_ENTER, InputEvent.CTRL_DOWN_MASK), "sendClipboard");
        composeArea.getActionMap().put("sendClipboard", new AbstractAction() {
            @Override
            public void actionPerformed(ActionEvent e) {
                sendComposeText();
            }
        });

        JScrollPane scroll = new JScrollPane(composeArea);
        scroll.setOpaque(false);
        scroll.getViewport().setOpaque(false);
        ModernScrollBarUI.styleScrollPane(scroll, false);
        inputWrap.add(scroll, BorderLayout.CENTER);

        JPanel actions = Karo.panel(new java.awt.GridLayout(1, 2, 8, 0));
        StyledButton pullBtn = new StyledButton(Lang.text("Panodan al", "Paste"), Theme.BG_CARD_ALT, Theme.BORDER, Theme.TEXT_PRIMARY, 10, Theme.FONT_SMALL, Theme.BORDER);
        pullBtn.addActionListener(e -> onPullSystemClipboard.accept(composeArea));

        StyledButton sendBtn = new StyledButton(Lang.text("Gönder", "Send"), Theme.ACCENT, Theme.ACCENT_HOVER, Theme.PILL_ACTIVE_FG, 10, Theme.FONT_SMALL);
        sendBtn.addActionListener(e -> sendComposeText());

        actions.add(pullBtn);
        actions.add(sendBtn);

        sendBtn.setToolTipText(Lang.text("Telefona gönder  ·  Ctrl+Enter", "Send to phone  ·  Ctrl+Enter"));
        JPanel heading = Karo.panel(new BorderLayout());
        heading.add(title);
        heading.add(Karo.label("Ctrl + Enter", Theme.FONT_SMALL, Theme.TEXT_MUTED), BorderLayout.EAST);

        card.add(heading, BorderLayout.NORTH);
        card.add(inputWrap, BorderLayout.CENTER);
        card.add(actions, BorderLayout.SOUTH);
        return card;
    }

    private JPanel buildHistorySection() {
        JPanel section = Karo.card(new BorderLayout(0, 16));
        JPanel controlsPanel = Karo.panel(new BorderLayout(0, 14));
        SegmentedControl filterControl = new SegmentedControl(
                List.of(Lang.text("Tümü", "All"), Lang.text("Masaüstü", "Desktop"), Lang.text("Telefon", "Phone")),
                index -> {
                    activeFilter = switch (index) {
                        case 1 -> FILTER_DESKTOP;
                        case 2 -> FILTER_PHONE;
                        default -> FILTER_ALL;
                    };
                    renderItems(latestSnapshot);
                }
        );

        JPanel rightControlsPanel = Karo.panel(new BorderLayout(8, 0));
        RoundedPanel searchWrap = new RoundedPanel(12, Theme.BG_INPUT, Theme.BORDER, new BorderLayout(6, 0));
        searchWrap.setBorder(new EmptyBorder(5, 10, 5, 8));
        searchWrap.setMinimumSize(new Dimension(110, 28));

        searchField = new JTextField(12) {
            @Override
            protected void paintComponent(Graphics g) {
                super.paintComponent(g);
                if (getText().isEmpty()) {
                    Graphics2D g2 = (Graphics2D) g.create();
                    g2.setRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING, RenderingHints.VALUE_TEXT_ANTIALIAS_ON);
                    g2.setFont(getFont());
                    g2.setColor(Theme.TEXT_MUTED);
                    FontMetrics fm = g2.getFontMetrics();
                    int y = (getHeight() - fm.getHeight()) / 2 + fm.getAscent();
                    g2.drawString(Lang.text("Geçmişte ara...", "Search history..."), 2, y);
                    g2.dispose();
                }
            }
        };
        searchField.setOpaque(false);
        searchField.setForeground(Theme.TEXT_PRIMARY);
        searchField.setCaretColor(Theme.TEXT_PRIMARY);
        searchField.setFont(Theme.FONT_SMALL);
        searchField.setBorder(BorderFactory.createEmptyBorder());
        searchField.setToolTipText(Lang.text("Pano geçmişinde ara", "Search clipboard history"));

        clearSearchBtn = new JLabel("×");
        clearSearchBtn.setFont(Theme.FONT_BODY_BOLD);
        clearSearchBtn.setForeground(Theme.TEXT_MUTED);
        clearSearchBtn.setCursor(Cursor.getPredefinedCursor(Cursor.HAND_CURSOR));
        clearSearchBtn.setToolTipText(Lang.text("Aramayı temizle", "Clear search"));
        clearSearchBtn.setVisible(false);
        clearSearchBtn.addMouseListener(new MouseAdapter() {
            @Override
            public void mouseClicked(MouseEvent e) {
                searchField.setText("");
                searchField.requestFocusInWindow();
            }

            @Override
            public void mouseEntered(MouseEvent e) {
                clearSearchBtn.setForeground(Theme.TEXT_PRIMARY);
            }

            @Override
            public void mouseExited(MouseEvent e) {
                clearSearchBtn.setForeground(Theme.TEXT_MUTED);
            }
        });

        searchField.getDocument().addDocumentListener(new DocumentListener() {
            @Override
            public void insertUpdate(DocumentEvent e) {
                clearSearchBtn.setVisible(!searchField.getText().isEmpty());
                renderItems(latestSnapshot);
            }

            @Override
            public void removeUpdate(DocumentEvent e) {
                clearSearchBtn.setVisible(!searchField.getText().isEmpty());
                renderItems(latestSnapshot);
            }

            @Override
            public void changedUpdate(DocumentEvent e) {
                clearSearchBtn.setVisible(!searchField.getText().isEmpty());
                renderItems(latestSnapshot);
            }
        });
        searchWrap.add(searchField, BorderLayout.CENTER);
        searchWrap.add(clearSearchBtn, BorderLayout.EAST);

        JPanel metaActions = new JPanel(new FlowLayout(FlowLayout.RIGHT, 8, 0));
        metaActions.setOpaque(false);

        countLabel = new JLabel(Lang.text("0 öğe", "0 items"));
        countLabel.setFont(Theme.FONT_SMALL);
        countLabel.setForeground(Theme.TEXT_MUTED);

        StyledButton clearBtn = new StyledButton(Lang.text("Temizle", "Clear"), Theme.BG_CARD, Theme.DANGER_HOVER, Theme.TEXT_PRIMARY, 10, Theme.FONT_SMALL, Theme.BORDER);
        clearBtn.addActionListener(e -> onClearAll.run());


        metaActions.add(clearBtn);

        rightControlsPanel.add(searchWrap, BorderLayout.CENTER);
        rightControlsPanel.add(metaActions, BorderLayout.EAST);

        JPanel heading = Karo.panel(new BorderLayout());
        heading.add(Karo.label(Lang.text("Pano geçmişi", "Clipboard history"), Theme.FONT_SECTION, Theme.TEXT_PRIMARY));
        heading.add(countLabel, BorderLayout.EAST);
        controlsPanel.add(heading, BorderLayout.NORTH);
        controlsPanel.add(rightControlsPanel, BorderLayout.CENTER);
        controlsPanel.add(filterControl, BorderLayout.SOUTH);

        listPanel = new JPanel();
        listPanel.setOpaque(false);
        listPanel.setLayout(new BoxLayout(listPanel, BoxLayout.Y_AXIS));
        listPanel.setBorder(new EmptyBorder(0, 0, 4, 4));

        history = new Karo.History(listPanel, "clip", Lang.text("Görüntülenecek metin yok", "No text to show"), Lang.text("Kopyalanan metinler burada görünür.", "Copied text appears here."));
        section.add(controlsPanel, BorderLayout.NORTH);
        section.add(history, BorderLayout.CENTER);
        return section;
    }

    public void renderItems(List<ClipboardItem> snapshot) {
        this.latestSnapshot = snapshot == null ? Collections.emptyList() : snapshot;
        listPanel.removeAll();
        String query = searchField.getText().trim().toLowerCase();

        int shownCount = 0;
        for (int i = 0; i < latestSnapshot.size(); i++) {
            ClipboardItem item = latestSnapshot.get(i);
            if (!matchesFilter(item, query)) {
                continue;
            }
            listPanel.add(buildItemCard(item, i));
            listPanel.add(Box.createVerticalStrut(6));
            shownCount++;
        }

        countLabel.setText(shownCount + Lang.text(" öğe", " items"));

        history.showRows(shownCount > 0);
        listPanel.revalidate();
        listPanel.repaint();
    }

    private boolean matchesFilter(ClipboardItem item, String query) {
        if (FILTER_DESKTOP.equals(activeFilter) && item.source() != Source.DESKTOP) {
            return false;
        }
        if (FILTER_PHONE.equals(activeFilter) && item.source() != Source.PHONE) {
            return false;
        }
        return query.isEmpty() || item.content().toLowerCase().contains(query);
    }

    private JPanel buildItemCard(ClipboardItem item, int index) {
        RoundedPanel row = new RoundedPanel(16, Theme.BG_INPUT, null, new BorderLayout(10, 8));
        row.setBorder(new EmptyBorder(12, 14, 12, 10));
        row.putClientProperty("html.disable", Boolean.TRUE);

        boolean fromPhone = item.source() == Source.PHONE;
        RoundedPanel badge = new RoundedPanel(
                8,
                fromPhone ? Theme.PHONE_BADGE_BG : Theme.DESKTOP_BADGE_BG,
                null,
                new FlowLayout(FlowLayout.LEFT, 8, 3)
        );
        JLabel badgeText = new JLabel(Lang.text(item.source().getLabel(), item.source().name().equals("PHONE") ? "Phone" : "Desktop"));
        badgeText.setFont(Theme.FONT_SMALL);
        badgeText.setForeground(fromPhone ? Theme.PHONE_BADGE_FG : Theme.DESKTOP_BADGE_FG);
        badge.add(badgeText);

        JPanel westWrap = new JPanel(new FlowLayout(FlowLayout.LEFT, 0, 2));
        westWrap.setOpaque(false);
        westWrap.add(badge);

        String singleLineText = item.content().replaceAll("\\s+", " ").trim();
        JLabel contentLabel = new JLabel(singleLineText);
        contentLabel.putClientProperty("html.disable", Boolean.TRUE);
        contentLabel.setForeground(Theme.TEXT_PRIMARY);
        contentLabel.setFont(Theme.FONT_BODY);
        contentLabel.setToolTipText(item.content());
        contentLabel.setMinimumSize(new Dimension(0, 0));
        contentLabel.setCursor(Cursor.getPredefinedCursor(Cursor.HAND_CURSOR));

        MouseAdapter rowHoverCopy = new MouseAdapter() {
            @Override
            public void mouseClicked(MouseEvent e) {
                if (e.getClickCount() == 2) {
                    onCopyItem.accept(item.content());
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
        };
        row.addMouseListener(rowHoverCopy);
        contentLabel.addMouseListener(rowHoverCopy);

        JPanel rightGroup = new JPanel(new FlowLayout(FlowLayout.RIGHT, 6, 0));
        rightGroup.setOpaque(false);

        JLabel timeLabel = new JLabel(item.formattedTime());
        timeLabel.setFont(Theme.FONT_SMALL);
        timeLabel.setForeground(Theme.TEXT_MUTED);

        int btnH = Math.max(24, Theme.scaled(26));
        Insets copyIns = new Insets(Theme.scaled(3), Theme.scaled(10), Theme.scaled(3), Theme.scaled(10));
        Insets delIns = new Insets(Theme.scaled(3), Theme.scaled(8), Theme.scaled(3), Theme.scaled(8));

        StyledButton copyBtn = new StyledButton(Lang.text("Kopyala", "Copy"), Theme.BG_CARD_ALT, Theme.BORDER, Theme.TEXT_PRIMARY, 8, Theme.FONT_SMALL, Theme.BORDER);
        copyBtn.setMargin(copyIns);
        copyBtn.setMinHeight(btnH);
        copyBtn.addActionListener(e -> onCopyItem.accept(item.content()));

        StyledButton deleteBtn = new StyledButton(Lang.text("Sil", "Delete"), Theme.BG_CARD_ALT, Theme.DANGER_HOVER, Theme.TEXT_PRIMARY, 8, Theme.FONT_SMALL, Theme.BORDER);
        deleteBtn.setMargin(delIns);
        deleteBtn.setMinHeight(btnH);
        deleteBtn.addActionListener(e -> onDeleteItem.accept(index));

        rightGroup.add(timeLabel);
        rightGroup.add(copyBtn);
        rightGroup.add(deleteBtn);

        row.add(westWrap, BorderLayout.WEST);
        row.add(contentLabel, BorderLayout.NORTH);
        row.add(rightGroup, BorderLayout.EAST);
        return row;
    }
}
