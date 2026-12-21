package agabridge.ui;

import java.awt.*;
import java.awt.image.BufferedImage;
import java.io.IOException;
import java.io.InputStream;
import javax.imageio.ImageIO;
import java.util.HashMap;
import java.util.Map;
import javax.swing.*;
import javax.swing.border.EmptyBorder;

/** Shared surfaces for the desktop tiles. Widths follow the viewport and UI zoom. */
final class Karo {
    private static final Map<String, BufferedImage> images = new HashMap<>();
    static final int GAP = 14;

    private Karo() {}

    static JPanel panel(LayoutManager layout) {
        JPanel panel = new JPanel(layout);
        panel.setOpaque(false);
        return panel;
    }

    static RoundedPanel card(LayoutManager layout) {
        RoundedPanel card = new RoundedPanel(23, Theme.BG_CARD, null, layout);
        card.setBorder(new EmptyBorder(20, 20, 20, 20));
        return card;
    }

    static JLabel label(String text, Font font, Color color) {
        JLabel label = new JLabel(text);
        label.setFont(font);
        label.setForeground(color);
        label.setMinimumSize(new Dimension(0, 0));
        label.setAlignmentX(Component.LEFT_ALIGNMENT);
        return label;
    }

    static BufferedImage image(String key) {
        if ("mark".equals(key)) return AppLogo.variant(Theme.accent);
        return images.computeIfAbsent(key, name -> {
            try (InputStream in = Karo.class.getResourceAsStream("/assets/karo/" + name + ".png")) {
                return in == null ? null : ImageIO.read(in);
            } catch (IOException ignored) {
                return null;
            }
        });
    }

    static void paintArt(Graphics2D g, String key, int x, int y, int width, int height) {
        BufferedImage image = image(key);
        if (image == null || width < 1 || height < 1) return;
        double scale = Math.min((double) width / image.getWidth(), (double) height / image.getHeight());
        int w = (int) (image.getWidth() * scale), h = (int) (image.getHeight() * scale);
        g.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BICUBIC);
        g.drawImage(image, x + (width - w) / 2, y + (height - h) / 2, w, h, null);
    }

    static JComponent art(String key, int w, int h) {
        return new JComponent() {
            @Override public Dimension getPreferredSize() {
                return new Dimension(Theme.scaled(w), Theme.scaled(h));
            }
            @Override protected void paintComponent(Graphics g) {
                paintArt((Graphics2D) g, key, 0, 0, getWidth(), getHeight());
            }
        };
    }

    static JPanel hero(String title, String caption, String icon) {
        JPanel hero = new JPanel(new BorderLayout(6, 0)) {
            @Override public Dimension getPreferredSize() {
                // A wrapping caption must never expand a packed window to the width of its owner.
                return new Dimension(Theme.scaled(310), Theme.scaled(90) + 32);
            }
            @Override protected void paintComponent(Graphics g) {
                Graphics2D graphics = (Graphics2D) g.create();
                graphics.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
                graphics.setPaint(new GradientPaint(0, 0, Theme.ACCENT_HOVER, getWidth(), getHeight(), Theme.ACCENT));
                graphics.fillRoundRect(0, 0, getWidth(), getHeight(), 46, 46);
                graphics.dispose();
            }
        };
        hero.setOpaque(false);
        hero.setBorder(new EmptyBorder(16, 22, 16, 12));
        JPanel text = panel(new GridBagLayout());
        GridBagConstraints c = new GridBagConstraints();
        c.fill = GridBagConstraints.HORIZONTAL;
        c.weightx = 1;
        c.gridx = 0;
        text.add(new WrapLabel(title, Theme.uiSemibold(25), Theme.PILL_ACTIVE_FG), c);
        if (!caption.isEmpty()) {
            c.insets = new Insets(5, 0, 0, 0);
            text.add(new WrapLabel(caption, Theme.FONT_BODY, Theme.PILL_ACTIVE_FG), c);
        }
        hero.add(text);
        hero.setAlignmentX(Component.LEFT_ALIGNMENT);
        hero.add(new JComponent() {
            @Override public Dimension getPreferredSize() {
                int width = hero.getWidth() > 0 ? hero.getWidth() / 3 : Theme.scaled(110);
                return new Dimension(Math.min(width, Theme.scaled(110)), Theme.scaled(90));
            }
            @Override protected void paintComponent(Graphics g) {
                paintArt((Graphics2D) g, icon, 0, 0, getWidth(), getHeight());
            }
        }, BorderLayout.EAST);
        return hero;
    }

    static JPanel stack(Component top, Component center, Component bottom) {
        JPanel stack = panel(new BorderLayout(0, GAP));
        stack.add(top, BorderLayout.NORTH);
        if (center != null) stack.add(center);
        if (bottom != null) stack.add(bottom, BorderLayout.SOUTH);
        stack.setAlignmentX(Component.LEFT_ALIGNMENT);
        return stack;
    }

    static JPanel stack(Component top, Component center) {
        return stack(top, center, null);
    }

    static JPanel compactRow(LayoutManager layout) {
        JPanel row = new JPanel(layout) {
            @Override public Dimension getMaximumSize() {
                return new Dimension(Integer.MAX_VALUE, getPreferredSize().height);
            }
        };
        row.setOpaque(false);
        row.setAlignmentX(Component.LEFT_ALIGNMENT);
        return row;
    }

    static JScrollPane scroll(Component content) {
        JScrollPane scroll = new JScrollPane(content);
        scroll.setOpaque(false);
        scroll.getViewport().setOpaque(false);
        ModernScrollBarUI.styleScrollPane(scroll, false);
        return scroll;
    }

    /** Use independent columns on a large window and one scrollable stack at high zoom. */
    static JScrollPane columns(Component left, Component right, double ratio, int threshold) {
        return scroll(columnsBody(left, right, ratio, threshold));
    }

    static JComponent columnsBody(Component left, Component right, double ratio, int threshold) {
        ScrollablePanel body = new ScrollablePanel(null) {
            private boolean vertical() {
                return getWidth() < Theme.scaled(threshold);
            }

            @Override public Dimension getPreferredSize() {
                int a = left.getPreferredSize().height, b = right.getPreferredSize().height;
                return new Dimension(0, vertical() ? a + b + GAP : Math.max(a, b));
            }

            @Override public boolean getScrollableTracksViewportHeight() {
                return getParent() != null && getParent().getHeight() >= getPreferredSize().height;
            }

            @Override public void doLayout() {
                int w = getWidth(), h = getHeight();
                if (vertical()) {
                    int a = left.getPreferredSize().height;
                    left.setBounds(0, 0, w, a);
                    right.setBounds(0, a + GAP, w, Math.max(0, h - a - GAP));
                } else {
                    int a = (int) ((w - GAP) * ratio);
                    left.setBounds(0, 0, a, h);
                    right.setBounds(a + GAP, 0, w - a - GAP, h);
                }
            }
        };
        body.add(left);
        body.add(right);
        return body;
    }

    static JPanel empty(String icon, String title, String hint) {
        JPanel box = panel(new GridBagLayout());
        GridBagConstraints c = new GridBagConstraints();
        c.gridx = 0;
        c.insets = new Insets(6, 0, 6, 0);
        box.add(art(icon, 94, 76), c);
        box.add(label(title, Theme.FONT_SECTION, Theme.TEXT_PRIMARY), c);
        box.add(label(hint, Theme.FONT_SMALL, Theme.TEXT_MUTED), c);
        return box;
    }

    /** Keep focus, scrolling and list mutations on the actual list when it has entries. */
    static final class History extends JPanel {
        private final CardLayout pages = new CardLayout();

        History(JPanel rows, String icon, String title, String hint) {
            setLayout(pages);
            setOpaque(false);
            ScrollablePanel wrap = new ScrollablePanel(new BorderLayout());
            wrap.add(rows, BorderLayout.NORTH);
            add(scroll(wrap), "rows");
            add(empty(icon, title, hint), "empty");
        }

        @Override public Dimension getPreferredSize() {
            return new Dimension(0, Theme.scaled(210));
        }

        void showRows(boolean hasRows) {
            pages.show(this, hasRows ? "rows" : "empty");
        }
    }
}
