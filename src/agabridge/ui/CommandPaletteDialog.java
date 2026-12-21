package agabridge.ui;

import java.awt.BorderLayout;
import java.awt.Component;
import java.awt.Cursor;
import java.awt.Dimension;
import java.awt.Point;
import java.awt.event.KeyAdapter;
import java.awt.event.KeyEvent;
import java.awt.event.MouseAdapter;
import java.awt.event.MouseEvent;
import java.awt.event.WindowAdapter;
import java.awt.event.WindowEvent;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import javax.swing.BorderFactory;
import javax.swing.Box;
import javax.swing.BoxLayout;
import javax.swing.JDialog;
import javax.swing.JFrame;
import javax.swing.JLabel;
import javax.swing.JPanel;
import javax.swing.JScrollPane;
import javax.swing.JTextField;
import javax.swing.SwingUtilities;
import javax.swing.border.EmptyBorder;
import javax.swing.event.DocumentEvent;
import javax.swing.event.DocumentListener;

/**
 * Ctrl+K ile acilan koyu temali hizli sayfa ve komut arama paleti.
 */
public final class CommandPaletteDialog extends JDialog {
    public record ActionItem(String title, String category, String shortcut, Runnable action) {
    }

    private final List<ActionItem> allItems;
    private final List<ActionItem> filtered = new ArrayList<>();
    private final JTextField searchField;
    private final JPanel listPanel;
    private final JScrollPane scrollPane;
    private int selectedIndex = 0;

    public static void showPalette(JFrame owner, List<ActionItem> items) {
        CommandPaletteDialog dialog = new CommandPaletteDialog(owner, items);
        dialog.setVisible(true);
    }

    private CommandPaletteDialog(JFrame owner, List<ActionItem> items) {
        super(owner, true);
        this.allItems = List.copyOf(items);
        setUndecorated(true);
        setBackground(Theme.BG_CARD);

        RoundedPanel shell = new RoundedPanel(16, Theme.BG_CARD, Theme.BORDER_FOCUS, new BorderLayout(0, 10));
        shell.setBorder(new EmptyBorder(14, 14, 14, 14));

        RoundedPanel searchWrap = new RoundedPanel(10, Theme.BG_INPUT, Theme.BORDER, new BorderLayout(8, 0));
        searchWrap.setBorder(new EmptyBorder(8, 12, 8, 12));

        javax.swing.JComponent searchBadge = new javax.swing.JComponent() {
            @Override
            protected void paintComponent(java.awt.Graphics g) {
                java.awt.Graphics2D g2 = (java.awt.Graphics2D) g.create();
                g2.setRenderingHint(java.awt.RenderingHints.KEY_ANTIALIASING, java.awt.RenderingHints.VALUE_ANTIALIAS_ON);
                g2.setColor(Theme.ACCENT);
                g2.setStroke(new java.awt.BasicStroke(1.7f, java.awt.BasicStroke.CAP_ROUND, java.awt.BasicStroke.JOIN_ROUND));
                int cy = getHeight() / 2;
                g2.drawOval(2, cy - 6, 9, 9);
                g2.drawLine(10, cy + 2, 14, cy + 6);
                g2.dispose();
            }
        };
        searchBadge.setPreferredSize(new Dimension(16, 16));

        searchField = new JTextField();
        searchField.setOpaque(false);
        searchField.setBorder(BorderFactory.createEmptyBorder());
        searchField.setForeground(Theme.TEXT_PRIMARY);
        searchField.setCaretColor(Theme.TEXT_PRIMARY);
        searchField.setFont(Theme.FONT_BODY);
        searchField.setToolTipText(Lang.text("Sayfa veya komut adı yazın", "Type a page or command name"));

        JLabel escHint = new JLabel("Esc");
        escHint.setFont(Theme.FONT_SMALL);
        escHint.setForeground(Theme.TEXT_MUTED);

        searchWrap.add(searchBadge, BorderLayout.WEST);
        searchWrap.add(searchField, BorderLayout.CENTER);
        searchWrap.add(escHint, BorderLayout.EAST);

        listPanel = new JPanel();
        listPanel.setOpaque(false);
        listPanel.setLayout(new BoxLayout(listPanel, BoxLayout.Y_AXIS));

        ScrollablePanel listWrap = new ScrollablePanel(new BorderLayout());
        listWrap.add(listPanel, BorderLayout.NORTH);

        int prefW = owner != null
                ? Math.min(Theme.scaled(510), Math.max(300, owner.getWidth() - 40))
                : Theme.scaled(510);
        scrollPane = new JScrollPane(listWrap);
        scrollPane.setOpaque(false);
        scrollPane.getViewport().setOpaque(false);
        scrollPane.setPreferredSize(new Dimension(prefW, Math.min(Theme.scaled(335), Math.max(125, (owner == null ? 720 : owner.getHeight()) - Theme.scaled(260)))));
        ModernScrollBarUI.styleScrollPane(scrollPane, false);

        shell.add(Karo.stack(Karo.hero(Lang.text("Komutlar", "Commands"), Lang.text("Sayfa veya işlem ara", "Search pages or actions"), "tune"), searchWrap), BorderLayout.NORTH);
        shell.add(scrollPane, BorderLayout.CENTER);
        setContentPane(shell);

        searchField.getDocument().addDocumentListener(new DocumentListener() {
            @Override
            public void insertUpdate(DocumentEvent e) {
                refilter();
            }

            @Override
            public void removeUpdate(DocumentEvent e) {
                refilter();
            }

            @Override
            public void changedUpdate(DocumentEvent e) {
                refilter();
            }
        });

        searchField.addKeyListener(new KeyAdapter() {
            @Override
            public void keyPressed(KeyEvent e) {
                switch (e.getKeyCode()) {
                    case KeyEvent.VK_ESCAPE -> {
                        dispose();
                        e.consume();
                    }
                    case KeyEvent.VK_DOWN -> {
                        moveSelection(1);
                        e.consume();
                    }
                    case KeyEvent.VK_UP -> {
                        moveSelection(-1);
                        e.consume();
                    }
                    case KeyEvent.VK_ENTER -> {
                        executeSelected();
                        e.consume();
                    }
                    default -> {
                    }
                }
            }
        });

        addWindowFocusListener(new WindowAdapter() {
            @Override
            public void windowLostFocus(WindowEvent e) {
                dispose();
            }
        });
        addWindowListener(new WindowAdapter() {
            @Override
            public void windowOpened(WindowEvent e) {
                WindowsWindowHelper.applyDarkPopupChrome(CommandPaletteDialog.this);
                SwingUtilities.invokeLater(() -> searchField.requestFocusInWindow());
            }
        });

        refilter();
        pack();
        if (owner != null) {
            Point loc = owner.getLocationOnScreen();
            int x = loc.x + Math.max(20, (owner.getWidth() - getWidth()) / 2);
            int y = loc.y + Math.max(48, Math.round(owner.getHeight() * 0.14f));
            setLocation(x, y);
        } else {
            setLocationRelativeTo(null);
        }
    }

    private void refilter() {
        String q = searchField.getText() == null ? "" : searchField.getText().trim().toLowerCase(Locale.forLanguageTag("tr"));
        filtered.clear();
        for (ActionItem item : allItems) {
            if (q.isEmpty()
                    || item.title().toLowerCase(Locale.forLanguageTag("tr")).contains(q)
                    || item.category().toLowerCase(Locale.forLanguageTag("tr")).contains(q)) {
                filtered.add(item);
            }
        }
        selectedIndex = filtered.isEmpty() ? -1 : 0;
        rebuildRows();
    }

    private void moveSelection(int delta) {
        if (filtered.isEmpty()) {
            return;
        }
        selectedIndex = (selectedIndex + delta + filtered.size()) % filtered.size();
        rebuildRows();
    }

    private void executeSelected() {
        if (selectedIndex < 0 || selectedIndex >= filtered.size()) {
            return;
        }
        ActionItem item = filtered.get(selectedIndex);
        dispose();
        if (item.action() != null) {
            item.action().run();
        }
    }

    private void rebuildRows() {
        listPanel.removeAll();
        if (filtered.isEmpty()) {
            JLabel empty = new JLabel(Lang.text("Eşleşen komut bulunamadı", "No matching commands"));
            empty.setFont(Theme.FONT_SMALL);
            empty.setForeground(Theme.TEXT_MUTED);
            empty.setBorder(new EmptyBorder(18, 12, 18, 12));
            empty.setAlignmentX(Component.LEFT_ALIGNMENT);
            listPanel.add(empty);
        } else {
            for (int i = 0; i < filtered.size(); i++) {
                final int idx = i;
                ActionItem item = filtered.get(i);
                boolean isSel = i == selectedIndex;

                RoundedPanel row = new RoundedPanel(
                        10,
                        isSel ? Theme.BG_CARD_ALT : Theme.BG_CARD,
                        isSel ? Theme.ACCENT : null,
                        new BorderLayout(10, 0)
                );
                row.setBorder(new EmptyBorder(8, 12, 8, 12));
                row.setAlignmentX(Component.LEFT_ALIGNMENT);
                row.setCursor(Cursor.getPredefinedCursor(Cursor.HAND_CURSOR));

                JPanel left = new JPanel(new BorderLayout(8, 0));
                left.setOpaque(false);
                left.setMinimumSize(new Dimension(0, 0));

                JLabel titleLbl = new JLabel(item.title());
                titleLbl.setFont(isSel ? Theme.FONT_BODY_BOLD : Theme.FONT_BODY);
                titleLbl.setForeground(Theme.TEXT_PRIMARY);
                titleLbl.setMinimumSize(new Dimension(0, 0));

                JLabel catLbl = new JLabel(item.category());
                catLbl.setFont(Theme.FONT_SMALL);
                catLbl.setForeground(Theme.TEXT_MUTED);

                left.add(titleLbl, BorderLayout.CENTER);
                left.add(catLbl, BorderLayout.EAST);
                row.add(left, BorderLayout.CENTER);

                if (item.shortcut() != null && !item.shortcut().isBlank()) {
                    RoundedPanel keyPill = new RoundedPanel(6, Theme.BG_INPUT, Theme.BORDER, new BorderLayout());
                    keyPill.setBorder(new EmptyBorder(2, 7, 2, 7));
                    JLabel keyLbl = new JLabel(item.shortcut());
                    keyLbl.setFont(Theme.FONT_SMALL);
                    keyLbl.setForeground(Theme.TEXT_SECONDARY);
                    keyPill.add(keyLbl, BorderLayout.CENTER);
                    row.add(keyPill, BorderLayout.EAST);
                }

                row.addMouseListener(new MouseAdapter() {
                    @Override
                    public void mouseClicked(MouseEvent e) {
                        selectedIndex = idx;
                        executeSelected();
                    }

                    @Override
                    public void mouseEntered(MouseEvent e) {
                        if (selectedIndex != idx) {
                            selectedIndex = idx;
                            rebuildRows();
                        }
                    }
                });

                listPanel.add(row);
                listPanel.add(Box.createVerticalStrut(4));
            }
        }
        listPanel.revalidate();
        listPanel.repaint();
    }
}
