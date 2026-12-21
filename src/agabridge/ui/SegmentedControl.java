package agabridge.ui;

import java.awt.BasicStroke;
import java.awt.Cursor;
import java.awt.Dimension;
import java.awt.FontMetrics;
import java.awt.Graphics;
import java.awt.Graphics2D;
import java.awt.RenderingHints;
import java.awt.event.MouseAdapter;
import java.awt.event.MouseEvent;
import java.util.List;
import java.util.function.IntConsumer;
import javax.swing.JComponent;
import javax.swing.Timer;

/**
 * Kayan secim kapsullu modern sekme secici (Segmented Control).
 */
public class SegmentedControl extends JComponent {
    private final List<String> items;
    private final IntConsumer onSelect;
    private int selectedIndex = 0;
    private int hoveredIndex = -1;
    private float indicatorPos = 0f;
    private final Timer slideTimer;

    public SegmentedControl(List<String> items, IntConsumer onSelect) {
        this.items = List.copyOf(items);
        this.onSelect = onSelect;
        setCursor(Cursor.getPredefinedCursor(Cursor.HAND_CURSOR));
        setFont(Theme.FONT_SMALL);

        slideTimer = new Timer(16, e -> stepSlide());

        addMouseListener(new MouseAdapter() {
            @Override
            public void mouseClicked(MouseEvent e) {
                int idx = indexAt(e.getX());
                if (idx >= 0 && idx != selectedIndex) {
                    setSelectedIndex(idx, true);
                }
            }

            @Override
            public void mouseExited(MouseEvent e) {
                hoveredIndex = -1;
                repaint();
            }
        });

        addMouseMotionListener(new MouseAdapter() {
            @Override
            public void mouseMoved(MouseEvent e) {
                int idx = indexAt(e.getX());
                if (idx != hoveredIndex) {
                    hoveredIndex = idx;
                    repaint();
                }
            }
        });
    }

    public void setSelectedIndex(int index, boolean notify) {
        if (index < 0 || index >= items.size()) {
            return;
        }
        this.selectedIndex = index;
        if (notify) {
            slideTimer.start();
            if (onSelect != null) {
                onSelect.accept(index);
            }
        } else {
            slideTimer.stop();
            this.indicatorPos = index;
            repaint();
        }
    }

    private void stepSlide() {
        float diff = selectedIndex - indicatorPos;
        if (Math.abs(diff) < 0.04f) {
            indicatorPos = selectedIndex;
            slideTimer.stop();
        } else {
            indicatorPos += diff * 0.35f;
        }
        repaint();
    }

    private int indexAt(int x) {
        int count = items.size();
        if (count == 0 || getWidth() <= 0) {
            return -1;
        }
        int pad = 4;
        float segW = (getWidth() - pad * 2f) / count;
        int idx = (int) ((x - pad) / segW);
        return (idx >= 0 && idx < count) ? idx : -1;
    }

    @Override
    public Dimension getPreferredSize() {
        FontMetrics fm = getFontMetrics(getFont());
        int maxTextWidth = 0;
        for (String item : items) {
            maxTextWidth = Math.max(maxTextWidth, fm.stringWidth(Lang.current(item)));
        }
        int segWidth = maxTextWidth + Math.max(20, Theme.scaled(24));
        int height = Math.max(32, fm.getHeight() + Math.max(16, Theme.scaled(16)));
        return new Dimension(segWidth * items.size() + 8, height);
    }

    @Override
    protected void paintComponent(Graphics g) {
        Graphics2D g2 = (Graphics2D) g.create();
        g2.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
        g2.setRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING, RenderingHints.VALUE_TEXT_ANTIALIAS_ON);

        int w = getWidth();
        int h = getHeight();
        int pad = 4;

        g2.setColor(Theme.BG_INPUT);
        g2.fillRoundRect(0, 0, w - 1, h - 1, h, h);
        g2.setColor(Theme.BORDER);
        g2.setStroke(new BasicStroke(1f));
        g2.drawRoundRect(0, 0, w - 1, h - 1, h, h);

        int count = items.size();
        if (count == 0) {
            g2.dispose();
            return;
        }

        float segW = (w - pad * 2f) / count;
        int pillX = Math.round(pad + indicatorPos * segW);
        int pillW = Math.round(segW);
        int pillH = h - pad * 2;

        g2.setColor(Theme.PILL_ACTIVE_BG);
        g2.fillRoundRect(pillX, pad, pillW, pillH, pillH, pillH);

        g2.setFont(getFont());
        FontMetrics fm = g2.getFontMetrics();

        for (int i = 0; i < count; i++) {
            String label = Lang.current(items.get(i));
            int segX = Math.round(pad + i * segW);
            int textW = fm.stringWidth(label);
            int textX = segX + (pillW - textW) / 2;
            int textY = (h - fm.getHeight()) / 2 + fm.getAscent();

            if (i == selectedIndex) {
                g2.setColor(Theme.PILL_ACTIVE_FG);
            } else if (i == hoveredIndex) {
                g2.setColor(Theme.TEXT_PRIMARY);
            } else {
                g2.setColor(Theme.TEXT_SECONDARY);
            }
            g2.drawString(label, textX, textY);
        }

        g2.dispose();
    }
}
