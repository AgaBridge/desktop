package agabridge.ui;

import agabridge.model.NotificationItem;
import java.awt.BorderLayout;
import java.awt.Component;
import java.awt.Container;
import java.awt.Cursor;
import java.awt.Dialog;
import java.awt.Dimension;
import java.awt.FlowLayout;
import java.awt.event.ActionEvent;
import java.awt.event.MouseAdapter;
import java.awt.event.MouseEvent;
import java.util.function.Consumer;
import javax.swing.AbstractAction;
import javax.swing.AbstractButton;
import javax.swing.BorderFactory;
import javax.swing.JComponent;
import javax.swing.JDialog;
import javax.swing.JLabel;
import javax.swing.JPanel;
import javax.swing.JScrollPane;
import javax.swing.JTextArea;
import javax.swing.KeyStroke;
import javax.swing.SwingUtilities;
import javax.swing.border.EmptyBorder;

final class NotificationDetails {
    private NotificationDetails() {}

    static void bind(JPanel row, Runnable open) {
        row.setFocusable(true);
        row.setCursor(Cursor.getPredefinedCursor(Cursor.HAND_CURSOR));
        row.getAccessibleContext().setAccessibleName(Lang.text("Bildirim detayını aç", "Open notification details"));
        row.getInputMap(JComponent.WHEN_FOCUSED).put(KeyStroke.getKeyStroke("ENTER"), "details");
        row.getInputMap(JComponent.WHEN_FOCUSED).put(KeyStroke.getKeyStroke("SPACE"), "details");
        row.getActionMap().put("details", new AbstractAction() {
            @Override public void actionPerformed(ActionEvent event) {
                open.run();
            }
        });
        addClickTarget(row, new MouseAdapter() {
            @Override public void mouseClicked(MouseEvent event) {
                if (SwingUtilities.isLeftMouseButton(event) && event.getClickCount() == 1) open.run();
            }
        });
    }

    private static void addClickTarget(Component target, MouseAdapter mouse) {
        if (target instanceof AbstractButton) return;
        target.addMouseListener(mouse);
        if (target instanceof Container container) {
            for (Component child : container.getComponents()) addClickTarget(child, mouse);
        }
    }

    static JTextArea readingArea(NotificationItem item) {
        String title = item.title() == null ? "" : item.title();
        String body = item.body() == null ? "" : item.body();
        String text = title.isBlank() ? body : body.isBlank() || body.equals(title)
                ? title : title + "\n\n" + body;
        JTextArea area = new JTextArea(text.isBlank() ? Lang.text("Bildirim metni yok.", "No notification text.") : text, 10, 44);
        area.setEditable(false);
        area.setLineWrap(true);
        area.setWrapStyleWord(true);
        area.setFont(Theme.FONT_BODY);
        area.setForeground(Theme.TEXT_PRIMARY);
        area.setBackground(Theme.BG_INPUT);
        area.setSelectionColor(Theme.ACCENT);
        area.setSelectedTextColor(Theme.PILL_ACTIVE_FG);
        area.setBorder(new EmptyBorder(10, 12, 10, 12));
        area.setCaretPosition(0);
        return area;
    }

    static void show(Component owner, NotificationItem item, Consumer<String> copy) {
        JDialog dialog = new JDialog(SwingUtilities.getWindowAncestor(owner),
                Lang.text("Bildirim detayı", "Notification details"), Dialog.ModalityType.DOCUMENT_MODAL);
        dialog.setDefaultCloseOperation(JDialog.DISPOSE_ON_CLOSE);

        JPanel root = new JPanel(new BorderLayout(0, 12));
        root.setBackground(Theme.BG_WORKSPACE);
        root.setBorder(new EmptyBorder(16, 16, 16, 16));
        String app = item.app() == null || item.app().isBlank() ? "" : " · " + item.app();
        JLabel meta = new JLabel(Lang.text(item.source().getLabel(), item.source().name().equals("PHONE") ? "Phone" : "Desktop") + app + " · " + item.formattedTime());
        meta.putClientProperty("html.disable", Boolean.TRUE);
        meta.setFont(Theme.FONT_SMALL_BOLD);
        meta.setForeground(Theme.TEXT_SECONDARY);

        JScrollPane scroll = new JScrollPane(readingArea(item),
                JScrollPane.VERTICAL_SCROLLBAR_AS_NEEDED, JScrollPane.HORIZONTAL_SCROLLBAR_NEVER);
        scroll.setBorder(BorderFactory.createLineBorder(Theme.BORDER));
        scroll.setPreferredSize(new Dimension(Theme.scaled(520), Theme.scaled(250)));

        JPanel actions = new JPanel(new FlowLayout(FlowLayout.RIGHT, 8, 0));
        actions.setOpaque(false);
        StyledButton copyButton = new StyledButton(Lang.text("Kopyala", "Copy"), Theme.BG_CARD_ALT,
                Theme.BORDER, Theme.TEXT_PRIMARY);
        String text = item.copyableText();
        copyButton.setEnabled(!text.isBlank());
        copyButton.addActionListener(event -> copy.accept(text));
        StyledButton close = new StyledButton(Lang.text("Kapat", "Close"), Theme.ACCENT, Theme.ACCENT_HOVER, Theme.PILL_ACTIVE_FG);
        close.addActionListener(event -> dialog.dispose());
        actions.add(copyButton);
        actions.add(close);

        root.add(meta, BorderLayout.NORTH);
        root.add(scroll, BorderLayout.CENTER);
        root.add(actions, BorderLayout.SOUTH);
        dialog.setContentPane(root);
        dialog.getRootPane().registerKeyboardAction(event -> dialog.dispose(), KeyStroke.getKeyStroke("ESCAPE"),
                JComponent.WHEN_IN_FOCUSED_WINDOW);
        dialog.pack();
        dialog.setLocationRelativeTo(owner);
        dialog.setVisible(true);
    }
}
